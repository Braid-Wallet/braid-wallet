package org.twistcoin.wallet

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONArray
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Public derivation data only, kept out of Android backups alongside the device-bound vault. */
internal class PublicAccountStore(context: Context) {
    private val file=AtomicFile(File(context.noBackupFilesDir,"wallet-public-account"))
    fun read(): PublicWalletAccount? = runCatching {
        file.openRead().use { input ->
            val bytes=ByteArray(121); var count=0
            while(count<bytes.size) { val read=input.read(bytes,count,bytes.size-count); if(read<0) break; count+=read }
            require(count<=120)
            PublicWalletAccount.decode(String(bytes,0,count,Charsets.US_ASCII))
        }
    }.getOrNull()
    fun save(account: PublicWalletAccount) {
        val output=file.startWrite()
        try { output.write(account.encode().toByteArray(Charsets.US_ASCII)); file.finishWrite(output) }
        catch(error: Exception) { file.failWrite(output); throw error }
    }
}

internal fun uniquePortfolioOutputs(outputs: List<VerifiedOutput>): List<VerifiedOutput> {
    val unique=linkedMapOf<Pair<String,Long>,VerifiedOutput>()
    outputs.forEach { output ->
        val id=output.claim.txid to output.claim.index.toLong()
        unique[id]?.let { previous -> require(previous==output) { "Conflicting wallet output" } }
        unique[id]=output
    }
    return unique.values.toList()
}

internal fun loadPortfolio(context: Context,account: PublicWalletAccount?,entries: List<ImportedKeyEntry>): AccountOverview {
    val outputs=mutableListOf<VerifiedOutput>(); var tip: Long?=null
    val history=mutableMapOf<String,Long>()
    if(account!=null) WalletNetwork.use(context,account) { connection ->
        BroadcastReconciliation(BroadcastJournal(context),connection::call).check()
        val result=AccountOverviewRepository(context,connection::call).loadOutputs(account)
        tip=result.first; outputs+=result.second; history.putAll(result.third)
    }
    entries.distinctBy { it.address }.forEach { entry ->
        WalletNetwork.useImported(context,TwistAddress.parse(entry.address)) { connection ->
            BroadcastReconciliation(BroadcastJournal(context),connection::call).check()
            val snapshot=FulcrumSpendRepository(connection::call).load(TwistAddress.parse(entry.address))
            require(tip==null || tip==snapshot.tip) { "Chain changed during balance update" }
            tip=snapshot.tip; outputs+=snapshot.outputs
            val rows=connection.call("blockchain.scripthash.get_history",JSONArray().put(TwistAddress.parse(entry.address).electrumHash)) as JSONArray
            require(rows.length()<=10_000)
            for(index in 0 until rows.length()) {
                val row=rows.getJSONObject(index); val id=row.getString("tx_hash"); val height=exactLong(row,"height")
                require(id.matches(Regex("[0-9a-f]{64}")) && height in -1..snapshot.tip)
                require(history[id]==null || history[id]==height); history[id]=height
            }
            require(history.size<=10_000)
        }
    }
    return AccountOverview.summarize(tip ?: 0,uniquePortfolioOutputs(outputs),BroadcastJournal(context).reservedInputs(),history.toList())
}

/** One owned address shown on the My wallet page. Display only. */
internal data class OwnedAddressRow(val label: String, val address: TwistAddress, val change: Boolean)

@Composable internal fun WalletPortfolioScreen(onWallet: ()->Unit,onImport: ()->Unit,onSend: ()->Unit,onReceive: ()->Unit,onScan: ()->Unit={},onShowAddress: (String)->Unit={},onConsolidate: ()->Unit={},
    walletPage: Boolean=false,onWalletPage: (Boolean)->Unit={},coinPage: String?=null,onCoinPage: (String?)->Unit={},onChainSend: (String)->Unit={},onSweep: (Chain?)->Unit={},onImportedSend: (String,ChainKeyEntry,Long?)->Unit={ _,_,_ -> }) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var total by remember { mutableStateOf<PortfolioDisplay?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var exists by remember { mutableStateOf(WalletVault(context).exists()) }
    val initialImports=remember { runCatching { ImportedKeyVault(context).entries() } }
    var importsReadable by remember { mutableStateOf(initialImports.isSuccess) }
    var imports by remember { mutableStateOf(initialImports.getOrDefault(emptyList())) }
    var account by remember { mutableStateOf(if(exists) PublicAccountStore(context).read() else null) }
    var selected by remember { mutableStateOf<HistoryItem?>(null) }
    var details by remember { mutableStateOf(TransactionState()) }
    var ownerAddresses by remember { mutableStateOf<List<TwistAddress>>(emptyList()) }
    var hdRows by remember { mutableStateOf<List<OwnedAddressRow>>(emptyList()) }
    var rows by remember { mutableStateOf<List<HistoryItem>>(emptyList()) }
    var updated by remember { mutableStateOf<Long?>(null) }
    var chainsReady by remember { mutableStateOf(ChainAccountStore(context).ready()) }
    val chainSnaps=remember { mutableStateMapOf<Chain,ChainSnapshot>().apply { Chain.values().forEach { c -> ChainCache.read(context,c)?.let { put(c,it) } } } }
    val chainBusy=remember { mutableStateMapOf<Chain,Boolean>() }
    // Confirmed coins on imported Bitcoin / Bitcoin Cash keys, counted in balances like imported TwistCoin keys.
    val chainImported=remember { mutableStateMapOf<Chain,Long>().apply { Chain.values().forEach { c -> put(c,ImportedChainTotals.read(context,c)) } } }
    val chainError=remember { mutableStateMapOf<Chain,String>() }
    val currency=remember { FiatPreference.read(context) }
    var prices by remember { mutableStateOf(PriceService.cached(context,currency)) }
    var chainReceive by remember { mutableStateOf<Pair<Chain,String>?>(null) }
    // true when the Receive pop-up shows the wallet's own receiving address (New address applies), false for a specific address.
    var chainReceiveIssued by remember { mutableStateOf(false) }
    var chooser by remember { mutableStateOf<String?>(null) }
    var chainTx by remember { mutableStateOf<Pair<Chain,HistoryItem>?>(null) }
    var chainFrom by remember { mutableStateOf<Chain?>(null) }
    // A full address scan is ~40+ server requests per coin, so returning to this page reuses a snapshot younger than a minute.
    fun refreshChains(force: Boolean=false) {
        chainsReady=ChainAccountStore(context).ready()
        if(!chainsReady) return
        val now=System.currentTimeMillis()
        Chain.values().forEach { chain -> if(chainBusy[chain]!=true && (force || !ChainCache.fresh(context,chain,chainSnaps[chain]?.at,now))) {
            chainBusy[chain]=true; chainError.remove(chain)
            scope.launch {
                try {
                    chainSnaps[chain]=withContext(Dispatchers.IO) { ChainScanner.load(context,chain) }
                    chainImported[chain]=withContext(Dispatchers.IO) { ImportedChainTotals.refresh(context,chain) }
                }
                catch(cancelled: CancellationException) { throw cancelled }
                catch(error: Exception) { chainError[chain]=if(error.message?.startsWith("Your ${chain.title} server")==true) "Your ${chain.title} server could not be reached. Showing the last known balance." else "Could not reach a ${chain.title} server. Showing the last known balance." }
                finally { chainBusy[chain]=false }
            }
        } }
        scope.launch {
            try { prices=withContext(Dispatchers.IO) { PriceService.refresh(context,currency) } }
            catch(cancelled: CancellationException) { throw cancelled } catch(error: Exception) { }
        }
    }
    fun update(unlock: Boolean=false) {
        busy=true; message=null
        scope.launch {
            // Set as soon as the Bitcoin / Bitcoin Cash public keys are saved, so the setup card goes even if the rest fails.
            var chainsSaved=false
            try {
                val result=withContext(Dispatchers.IO) {
                    val public=if(unlock) WalletVault(context).unlockWallet().use { secret ->
                        val words=WalletEntropy.recoveryWords(secret.entropy)
                        // Same recovery words: Bitcoin m/84'/0'/0' and Bitcoin Cash m/44'/145'/0' public keys, saved once.
                        chainsSaved=runCatching { ChainAccountStore(context).saveFromWords(words) }.isSuccess
                        WalletDerivation.publicAccount(words,secret.descriptor.coinType).also { PublicAccountStore(context).save(it) }
                    } else account
                    val entries=ImportedKeyVault(context).entries()
                    val hd=public?.let { value ->
                        val indices=AddressIndexStore(context,value.walletId).read()
                        require(!indices.discoveryRequired) { "Complete recovery scanning first" }
                        (0 until maxOf(1,indices.receive)).map { OwnedAddressRow("Address ${it+1}",value.address(0,it),false) }+
                            (0 until indices.change).map { OwnedAddressRow("Change ${it+1}",value.address(1,it),true) }
                    } ?: emptyList()
                    Triple(public to hd,entries,loadPortfolioDisplay(hd.map { it.address }+entries.map { TwistAddress.parse(it.address) }))
                }
                account=result.first.first; hdRows=result.first.second; imports=result.second; importsReadable=true; total=result.third
                LatestBalances.record(result.third,result.second.map { it.address })
                updated=System.currentTimeMillis()
                withContext(Dispatchers.IO) { PortfolioCache.save(context,result.third,updated!!) }
                if(unlock) refreshChains()
            } catch(cancelled: CancellationException) { throw cancelled }
            catch(error: Exception) {
                account=if(exists) PublicAccountStore(context).read() else null
                message=if(error.message=="Complete recovery scanning first") "Open Backup & security and check wallet history to finish restoring your balance."
                    else "Could not reach the balance service. Tap refresh to try again. Your wallet is unchanged."
            }
            finally { busy=false; if(chainsSaved && !chainsReady) refreshChains(force=true) }
        }
    }
    val credential=rememberLauncherForActivityResult(WalletCredentialContract()) { result ->
        if(result.resultCode==Activity.RESULT_OK) update(true) else { busy=false; message="Unlock cancelled. Your wallet is unchanged." }
    }
    fun refresh() {
        exists=WalletVault(context).exists()
        if(exists && account==null) {
            val intent=(context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).createConfirmDeviceCredentialIntent("Wallet balance","Unlock once to enable wallet balance updates")
            if(intent==null) message="Set a phone screen lock to unlock your wallet."
            else { busy=true; runCatching { walletExternalLaunch { credential.launch(intent) } }.onFailure { busy=false; message="Phone unlock could not open. Try again." } }
        } else { update(); refreshChains(force=true) }
    }
    /** One phone unlock to create the Bitcoin and Bitcoin Cash public keys from the existing recovery words. */
    fun setupChains() {
        val intent=(context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).createConfirmDeviceCredentialIntent("Add Bitcoin and Bitcoin Cash","Unlock once to set up Bitcoin and Bitcoin Cash with your recovery words")
        if(intent==null) message="Set a phone screen lock to unlock your wallet."
        else { busy=true; runCatching { walletExternalLaunch { credential.launch(intent) } }.onFailure { busy=false; message="Phone unlock could not open. Try again." } }
    }
    LaunchedEffect(Unit) {
        if(account!=null || (!exists && imports.isNotEmpty())) {
            // Show the last confirmed balances from this phone at once; the live update below replaces them.
            runCatching { withContext(Dispatchers.IO) {
                val hd=account?.let { value ->
                    val indices=AddressIndexStore(context,value.walletId).read()
                    if(indices.discoveryRequired) null else
                    (0 until maxOf(1,indices.receive)).map { OwnedAddressRow("Address ${it+1}",value.address(0,it),false) }+
                        (0 until indices.change).map { OwnedAddressRow("Change ${it+1}",value.address(1,it),true) }
                } ?: emptyList()
                hd to PortfolioCache.read(context,hd.map { it.address }+imports.map { TwistAddress.parse(it.address) })
            } }.getOrNull()?.let { (hd,cached) -> if(cached!=null && total==null) { hdRows=hd; total=cached.first; updated=cached.second } }
            update()
        }
        refreshChains()
    }
    // Keep Bitcoin / Bitcoin Cash current while this page is on screen: every 20 seconds while a payment is waiting to
    // confirm (or was just sent from this phone), otherwise every 2 minutes. Paused while the app is in the background.
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        while(true) {
            val waiting=chainSnaps.values.any { s -> s.unconfirmed!=0L || s.history.any { it.height<=0 } } ||
                Chain.values().any { ChainPending.recent(context,it,10*60_000L) }
            kotlinx.coroutines.delay(if(waiting) 20_000L else 120_000L)
            if(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) refreshChains(force=true)
        }
    }
    // A payment was just sent from this phone: it already shows in Activity; fetch the new balances now, and again
    // shortly after in case the server had not listed it yet.
    val sentVersion=LocalSends.version.intValue
    val openedAt=remember { sentVersion }
    LaunchedEffect(sentVersion) {
        if(sentVersion==openedAt) return@LaunchedEffect
        repeat(2) { round ->
            kotlinx.coroutines.delay(if(round==0) 1_500L else 8_000L)
            if(!busy && (account!=null || (!exists && imports.isNotEmpty()))) update()
            refreshChains(force=true)
        }
    }
    LaunchedEffect(total) {
        val overview=total ?: return@LaunchedEffect
        val basic=overview.history.take(20).map { (id,height) -> HistoryItem(id,height,null,if(height>0) overview.tip-height+1 else 0) }
        rows=basic
        val owners=withContext(Dispatchers.IO) {
            val hd=account?.let { public ->
                val indices=AddressIndexStore(context,public.walletId).read()
                (0 until indices.receive).map { public.address(0,it) }+(0 until indices.change).map { public.address(1,it) }
            } ?: emptyList()
            (hd+imports.map { TwistAddress.parse(it.address) }).distinctBy { it.scriptHex }
        }
        ownerAddresses=owners
        if(owners.isNotEmpty()) rows=withContext(Dispatchers.IO) {
            val slots=Semaphore(3)
            basic.map { item -> async { slots.withPermit {
                try { transactionSummary(item,ExplorerRepository.fetchJson("/api/tx/${item.txid}"),owners) }
                catch(cancelled: CancellationException) { throw cancelled }
                catch(error: Exception) { item }
            } } }.awaitAll()
        }
    }
    fun openTransaction(item: HistoryItem) {
        selected=item
        val address=account?.address(0,0) ?: imports.firstOrNull()?.let { TwistAddress.parse(it.address) } ?: return
        scope.launch {
            details=TransactionState(loading=true)
            try { val loaded=ExplorerRepository().loadPortfolioTransaction(item.txid,ownerAddresses.ifEmpty { listOf(address) }); if(selected?.txid==item.txid) details=TransactionState(details=loaded) }
            catch(cancelled: CancellationException) { throw cancelled }
            catch(error: Exception) { if(selected?.txid==item.txid) details=TransactionState(error="Could not load transaction details. Try again when connected.") }
        }
    }
    var exactBalance by rememberSaveable { mutableStateOf(false) }
    val balanceText=total?.let { if(exactBalance) formatTwistShort(it.confirmed) else formatTwistRounded(it.confirmed) } ?: if(!exists && imports.isEmpty() && importsReadable) "0" else "—"
    val hdBalance=total?.let { recoveryWalletWisps(it,imports.map { entry -> entry.address }) }
    val needsUnlock=exists && account==null
    val names=remember(hdRows,imports,walletPage) {
        hdRows.associate { it.address.text to (OwnedLabels.read(context,it.address.text) ?: it.label) } +
            imports.associate { it.address to (OwnedLabels.read(context,it.address) ?: "Imported wallet") }
    }

    BackHandler(enabled=walletPage) { onWalletPage(false) }
    val openChain=coinPage?.let { name -> Chain.values().firstOrNull { it.name==name } }
    /** Shows the wallet's Bitcoin / Bitcoin Cash receiving address; fresh = "New address" (no limit; every one is watched). */
    fun receiveChain(chain: Chain, fresh: Boolean=false) {
        val account=ChainAccountStore(context).read(chain) ?: return
        val next=chainSnaps[chain]?.nextReceive ?: 0
        val index=if(fresh) ChainReceiveIndex.next(context,chain,next) else ChainReceiveIndex.current(context,chain,next)
        chainReceiveIssued=true
        chainReceive=chain to account.address(0,index).text
    }
    if(openChain!=null && !walletPage) {
        CoinPage(openChain,chainSnaps[openChain],prices,chainBusy[openChain]==true,chainError[openChain],importedTotal=chainImported[openChain] ?: 0L,onImportedTotal={ chainImported[openChain]=it },onBackup=onWallet,
            onBack={ onCoinPage(null) },onReceive={ receiveChain(openChain) },onRefresh={ refreshChains(force=true) },
            onShowAddress={ chainReceiveIssued=false; chainReceive=openChain to it },onSend={ onChainSend(openChain.name) },onSweep={ onSweep(openChain) },onImportedSend={ entry,balance -> onImportedSend(openChain.name,entry,balance) })
    } else if(walletPage) {
        MyWalletPage(hdBalance=hdBalance,names=names,rows=hdRows,snapshots=total?.snapshots ?: emptyList(),history=LocalSends.merge(context,"TWIST",rows),busy=busy,
            onBack={ onWalletPage(false) },onSend=onSend,onReceive=onReceive,onBackup=onWallet,onShowAddress=onShowAddress,onTransaction={ openTransaction(it) },onConsolidate=onConsolidate)
    } else Column(Modifier.testTag("owned-wallet-content").fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(20.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            BraidLogo(34.dp)
            Spacer(Modifier.width(10.dp))
            Text("Braid Wallet",fontSize=24.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=(-0.3).sp)
            Spacer(Modifier.weight(1f))
            OutlinedIconButton(onClick={ refresh() },enabled=!busy,modifier=Modifier.semantics { contentDescription="Update wallet balance" }) {
                if(busy) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp) else TwistIconView(TwistIcon.REFRESH,MaterialTheme.colorScheme.onSurface,20.dp)
            }
        }
        val darkTheme=MaterialTheme.colorScheme.background.luminance()<0.5f
        Surface(color=TwistColors.Ink,contentColor=Color.White,shape=RoundedCornerShape(24.dp),border=if(darkTheme) androidx.compose.foundation.BorderStroke(1.dp,Color(0xff34445a)) else null,modifier=Modifier.fillMaxWidth()) {
            Column(Modifier.padding(22.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(chainsReady) {
                    // Same basis as the coin rows: a send in progress is already taken off, incoming coins count once confirmed.
                    val valued=Chain.values().associateWith { c -> chainSnaps[c]?.let { PriceService.value(prices,c,maxOf(0L,it.shown)+(chainImported[c] ?: 0L)) } }
                    val missing=valued.filterValues { it==null }.keys
                    val valueText=if(prices!=null && missing.size<valued.size) PriceService.format(prices!!.currency,valued.values.filterNotNull().sum()) else "—"
                    Text("Portfolio value",style=MaterialTheme.typography.bodyMedium,color=TwistColors.InkMuted)
                    Text(valueText,fontSize=if(valueText.length>9) 30.sp else 38.sp,fontWeight=FontWeight.ExtraBold,color=Color.White,maxLines=1)
                    Text("Bitcoin and Bitcoin Cash at market prices"+
                        (if(missing.isNotEmpty() && missing.size<valued.size) " (not yet including "+missing.joinToString(" or ") { it.title }+")" else "")+
                        (prices?.takeIf { System.currentTimeMillis()-it.at>3_600_000L }?.let { " · prices from "+DateText.dateTime(it.at) } ?: "")+
                        ". TwistCoin has no market price yet.",style=MaterialTheme.typography.bodySmall,color=TwistColors.InkMuted)
                    Spacer(Modifier.height(4.dp))
                    Text("TwistCoin",style=MaterialTheme.typography.bodySmall,color=TwistColors.InkMuted)
                    Row(verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(balanceText,fontSize=22.sp,fontWeight=FontWeight.Bold,color=Color.White,maxLines=1,
                            modifier=Modifier.clickable(onClickLabel="Show exact balance") { exactBalance=!exactBalance })
                        Text("TWIST",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=TwistColors.InkMuted,modifier=Modifier.padding(bottom=3.dp))
                    }
                } else {
                Text("Total wallet balance",style=MaterialTheme.typography.bodyMedium,color=TwistColors.InkMuted)
                Row(verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(balanceText,fontSize=if(balanceText.length>12) 30.sp else 40.sp,fontWeight=FontWeight.ExtraBold,color=Color.White,maxLines=1,
                        modifier=Modifier.clickable(onClickLabel="Show exact balance") { exactBalance=!exactBalance })
                    Text("TWIST",fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=TwistColors.InkMuted,modifier=Modifier.padding(bottom=6.dp))
                }
                }
                updated?.let { at ->
                    val stamp=if(System.currentTimeMillis()-at>12*3600_000L) DateText.dateTime(at) else DateText.time(at)
                    Text(if(busy) "Confirmed · $stamp · updating…" else "Confirmed · updated $stamp",style=MaterialTheme.typography.bodySmall,color=TwistColors.InkMuted) }
                total?.let { value -> if(value.pending!=null && value.pending!=0L) Text("Not confirmed yet: ${if(value.pending>0) "+" else "−"}${formatTwistShort(Math.abs(value.pending))} TWIST",style=MaterialTheme.typography.bodySmall,color=TwistColors.InkMuted) }
                if(needsUnlock) TextButton(onClick={ refresh() },enabled=!busy,contentPadding=PaddingValues(0.dp)) { Text("Unlock and show balance",color=Color.White,fontWeight=FontWeight.Bold) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    HomeAction("Send",TwistIcon.SEND,TwistColors.Accent,Modifier.weight(1f)) { if(chainsReady) chooser="Send" else onSend() }
                    HomeAction("Receive",TwistIcon.RECEIVE,TwistColors.InkRaised,Modifier.weight(1f)) { if(chainsReady) chooser="Receive" else onReceive() }
                    HomeAction("Scan",TwistIcon.SCAN,TwistColors.InkRaised,Modifier.weight(1f),onScan)
                }
            }
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
        if(!importsReadable) Text("Imported wallets could not be read. Your balance has not been calculated.",style=MaterialTheme.typography.bodySmall)

        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            SectionHeader("Your coins")
            CoinRow({ TwistLogo(40.dp) },"TwistCoin",if(!exists) "Create or restore your wallet" else null,
                if(exists) hdBalance?.let { formatTwistRounded(it) } else null,"TWIST",null,accent=if(chainsReady) TwistCoinColor else null) { if(exists) onWalletPage(true) else onWallet() }
            imports.forEach { entry ->
                val label=context.getSharedPreferences("owned-wallet-labels",Context.MODE_PRIVATE).getString(entry.address,null) ?: "Imported wallet"
                val snapshot=total?.snapshots?.firstOrNull { it.address.text==entry.address }
                WalletRow(title=label,subtitle="Imported key · ${entry.address.take(10)}…",amount=snapshot?.let { formatTwistRounded(it.confirmedWisps) },onClick=onImport)
            }
            if(exists && chainsReady) Chain.values().forEach { chain ->
                val snap=chainSnaps[chain]
                val imported=chainImported[chain] ?: 0L
                CoinRow({ CoinIcon(chain) },chain.title,if(chainBusy[chain]==true && snap==null) "Loading…" else snap?.pendingText ?: if(imported>0) "Includes imported keys" else null,
                    snap?.let { formatTwistShort(it.shown+imported) },chain.symbol,snap?.let { s -> PriceService.value(prices,chain,maxOf(0L,s.shown)+imported)?.let { PriceService.format(prices!!.currency,it) } },accent=chain.color) { onCoinPage(chain.name) }
            }
            if(exists && !chainsReady) Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) { CoinIcon(Chain.BTC,32.dp); CoinIcon(Chain.BCH,32.dp)
                        Text("Bitcoin and Bitcoin Cash",fontWeight=FontWeight.Bold,fontSize=15.sp) }
                    Text("Add them to this wallet using your existing recovery words. One phone unlock; nothing is sent anywhere.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    SolidButton("Add Bitcoin & Bitcoin Cash",TwistIcon.PLUS,background=TwistColors.Accent,enabled=!busy,modifier=Modifier.fillMaxWidth()) { setupChains() }
                }
            }
        }

        if(total!=null || chainSnaps.isNotEmpty()) Column {
            SectionHeader("Recent activity")
            Spacer(Modifier.height(6.dp))
            // All coins together, newest first; anything not yet confirmed at the top.
            // A row whose time is not known yet (TwistCoin details still loading) takes the time of the newer row above it
            // in its own coin's list, so it stays in place instead of dropping to the bottom.
            fun timed(list: List<HistoryItem>, chain: Chain?): List<Triple<HistoryItem,Chain?,Long>> {
                var last=System.currentTimeMillis()/1000
                return list.map { item -> val t=item.timestamp ?: last; last=t; Triple(item,chain,t) }
            }
            // Payments just sent from this phone show at once, before the server lists them.
            val combined=(timed(LocalSends.merge(context,"TWIST",rows),null)+chainSnaps.values.flatMap { s -> timed(LocalSends.merge(context,s.chain.name,s.history).take(15),s.chain) })
                .sortedWith(compareByDescending<Triple<HistoryItem,Chain?,Long>> { it.first.height<=0 }.thenByDescending { it.third })
                .take(12).map { it.first to it.second }
            if(combined.isEmpty()) Text("No transactions yet",color=MaterialTheme.colorScheme.onSurfaceVariant)
            combined.forEach { (item,chain) ->
                if(chain==null) TransactionRow(item,names,unit=if(chainsReady) "TWIST" else null,coin=if(chainsReady) TwistCoinColor else null) { openTransaction(item) }
                else TransactionRow(item,chainSnaps[chain]?.addresses?.associate { it.address.text to (OwnedLabels.read(context,it.address.text) ?: chain.title) } ?: emptyMap(),unit=chain.symbol,coin=chain.color) { chainTx=chain to item }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    chooser?.let { action ->
        // Bottom panel listing each coin with its balance; tapping one opens Send or Receive for it.
        CoinPickerSheet(action,onDismiss={ chooser=null },options=buildList {
            add(CoinPick({ TwistLogo(40.dp) },"TwistCoin","$balanceText TWIST",null) { chooser=null; if(action=="Send") onSend() else onReceive() })
            Chain.values().forEach { chain ->
                val snap=chainSnaps[chain]
                add(CoinPick({ CoinIcon(chain,40.dp) },chain.title,snap?.let { "${formatTwistShort(it.shown)} ${chain.symbol}" } ?: chain.symbol,
                    snap?.let { s -> PriceService.value(prices,chain,maxOf(0L,s.shown))?.let { PriceService.format(prices!!.currency,it) } }) {
                    chooser=null
                    if(action!="Send") receiveChain(chain)
                    // With imported keys on this coin, ask where to send from (same as TwistCoin); otherwise go straight to Send.
                    else if(runCatching { ChainKeyVault(context).entries().isNotEmpty() }.getOrDefault(false)) chainFrom=chain
                    else onChainSend(chain.name) })
            }
        })
    }
    chainFrom?.let { chain ->
        val keys=remember(chain) { runCatching { ChainKeyVault(context).entries() }.getOrDefault(emptyList()) }
        val balances=remember(chain) { mutableStateMapOf<String,Long>() }
        LaunchedEffect(chain) {
            keys.map { entry -> async { runCatching { withContext(Dispatchers.IO) { ImportedChainSpend.balance(chain,entry).confirmed } }.getOrNull()?.let { balances[entry.id]=it } } }.awaitAll()
        }
        val snap=chainSnaps[chain]
        CoinPickerSheet("Send ${chain.symbol}",onDismiss={ chainFrom=null },question="Choose where to send from",options=buildList {
            add(CoinPick({ CoinIcon(chain,40.dp) },"${chain.title} wallet",snap?.let { "${formatTwistShort(it.shown)} ${chain.symbol}" } ?: chain.symbol,
                snap?.let { s -> PriceService.value(prices,chain,maxOf(0L,s.shown))?.let { PriceService.format(prices!!.currency,it) } }) { chainFrom=null; onChainSend(chain.name) })
            keys.forEach { entry ->
                add(CoinPick({ KeyBadge() },entry.name,balances[entry.id]?.let { "${formatTwistShort(it)} ${chain.symbol}" } ?: "Checking balance…",
                    shortAddress(entry.receiveAddress(chain).substringAfter(':'))) { chainFrom=null; onImportedSend(chain.name,entry,balances[entry.id]) })
            }
        })
    }
    chainTx?.let { (chain,item) ->
        val snap=chainSnaps[chain]
        if(snap==null) chainTx=null
        else ChainTransactionDialog(chain,item,snap.tip,snap.addresses.map { it.address.scriptHex }.toSet(),
            snap.addresses.associate { it.address.text to (OwnedLabels.read(context,it.address.text) ?: chain.title) }) { chainTx=null }
    }
    chainReceive?.let { (chain,address) ->
        // Same layout as Receive TWIST: QR, address with copy, New address, Share, Import a private key, Close.
        ReceiveAddressDialog(address,onClose={ chainReceive=null },onNewAddress=if(chainReceiveIssued) ({ receiveChain(chain,fresh=true) }) else null,
            onImport={ chainReceive=null; onSweep(chain) },title="Receive ${chain.symbol}",icon={ CoinIcon(chain,28.dp) })
    }
    selected?.let { item ->
        val address=account?.address(0,0) ?: imports.firstOrNull()?.let { TwistAddress.parse(it.address) }
        if(address!=null && total!=null) TransactionDetailsDialog(item,WalletSnapshot(address,total!!.confirmed,total!!.pending,emptyList(),total!!.history.size.toLong(),total!!.tip,System.currentTimeMillis(),0),false,details,onRetry={ openTransaction(item) },onClose={ selected=null },portfolio=true)
    }
}

@Composable private fun HomeAction(label: String,icon: TwistIcon,background: Color,modifier: Modifier,onClick: ()->Unit) {
    Surface(onClick=onClick,color=background,contentColor=Color.White,shape=RoundedCornerShape(16.dp),modifier=modifier.heightIn(min=64.dp)) {
        Column(Modifier.padding(vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)) {
            TwistIconView(icon,Color.White,22.dp)
            Text(label,fontWeight=FontWeight.Bold,fontSize=14.sp)
        }
    }
}

@Composable private fun WalletRow(title: String,subtitle: String?,amount: String?,onClick: ()->Unit) {
    Surface(onClick=onClick,color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal=16.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            TwistLogo(40.dp)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(title,fontWeight=FontWeight.Bold,fontSize=15.sp)
                subtitle?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if(amount!=null) Column(horizontalAlignment=Alignment.End) {
                Text(amount,fontWeight=FontWeight.Bold,fontSize=15.sp)
                Text("TWIST",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TwistIconView(TwistIcon.CHEVRON,MaterialTheme.colorScheme.onSurfaceVariant,18.dp)
        }
    }
}

@Composable private fun MyWalletPage(hdBalance: Long?,names: Map<String,String>,rows: List<OwnedAddressRow>,snapshots: List<WalletSnapshot>,history: List<HistoryItem>,busy: Boolean,
    onBack: ()->Unit,onSend: ()->Unit,onReceive: ()->Unit,onBackup: ()->Unit,onShowAddress: (String)->Unit,onTransaction: (HistoryItem)->Unit,onConsolidate: ()->Unit) {
    Column(Modifier.testTag("my-wallet-page").fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=onBack,modifier=Modifier.semantics { contentDescription="Back" }) { TwistIconView(TwistIcon.BACK,MaterialTheme.colorScheme.onSurface) }
        }
        var exact by remember { mutableStateOf(false) }
        var breakdown by remember { mutableStateOf(false) }
        CoinHeaderCard({ TwistLogo(52.dp) },"TwistCoin",status=if(busy) "Updating…" else null,
            amount=hdBalance?.let { if(exact) formatTwistShort(it) else formatTwistRounded(it) },unit="TWIST",value=null,
            accent=TwistCoinColor,onAmountClick={ exact=!exact },onDetails={ breakdown=true })
        if(breakdown) TwistBalanceDialog(hdBalance) { breakdown=false }
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Button(onClick=onSend,modifier=Modifier.weight(1f).heightIn(min=52.dp),shape=RoundedCornerShape(14.dp)) { Text("Send",fontWeight=FontWeight.Bold) }
            Button(onClick=onReceive,modifier=Modifier.weight(1f).heightIn(min=52.dp),shape=RoundedCornerShape(14.dp),colors=ButtonDefaults.buttonColors(containerColor=solidInk(),contentColor=Color.White)) { Text("Receive",fontWeight=FontWeight.Bold) }
        }
        val context=LocalContext.current
        var labelsVersion by remember { mutableStateOf(0) }
        var showEmpty by rememberSaveable { mutableStateOf(false) }
        var renaming by remember { mutableStateOf<OwnedAddressRow?>(null) }
        val balanceOf={ row: OwnedAddressRow -> snapshots.firstOrNull { it.address.scriptHex==row.address.scriptHex }?.confirmedWisps }
        val funded=rows.filter { (balanceOf(it) ?: 0L)>0L }.sortedByDescending { balanceOf(it) ?: 0L }
        val shown=funded
        val empty=rows.filter { it !in shown && !it.change }
        @Composable fun AddressRowView(row: OwnedAddressRow) {
            val balance=balanceOf(row)
            val name=remember(labelsVersion,row) { OwnedLabels.read(context,row.address.text) } ?: row.label
            Surface(onClick={ renaming=row },color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth().testTag("owned-address-row")) {
                Column(Modifier.padding(horizontal=16.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(name,fontWeight=FontWeight.Bold,fontSize=14.sp,modifier=Modifier.weight(1f))
                        Text(balance?.let { "${formatTwistShort(it)} TWIST" } ?: "—",fontWeight=FontWeight.Bold,fontSize=14.sp)
                    }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(shortAddress(row.address.text),fontFamily=FontFamily.Monospace,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,modifier=Modifier.weight(1f))
                    }
                }
            }
        }
        var tab by rememberSaveable { mutableStateOf(0) }
        WalletTabs(listOf("Activity","Addresses"),tab) { tab=it }
        if(tab==1) Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            SectionHeader("Where your coins are",caption="Tap an address to name it or copy it")
            if(rows.isEmpty()) Text(if(busy) "Loading addresses…" else "Tap refresh on the Wallet page to load your addresses.",color=MaterialTheme.colorScheme.onSurfaceVariant)
            shown.forEach { AddressRowView(it) }
            if(empty.isNotEmpty()) {
                NavButton(if(showEmpty) "Hide empty addresses" else "Show ${empty.size} empty ${if(empty.size==1) "address" else "addresses"}",TwistIcon.SEARCH,accent=MaterialTheme.colorScheme.onSurfaceVariant,arrow=false) { showEmpty=!showEmpty }
                if(showEmpty) empty.forEach { AddressRowView(it) }
            }
            Spacer(Modifier.height(4.dp))
            NavButton("Consolidate: merge small payments",TwistIcon.COINS,modifier=Modifier.fillMaxWidth(),onClick=onConsolidate)
            Text("Combines many small payments, such as mining rewards, into one coin in your wallet. It costs only a small network fee and makes later sends quicker and cheaper.",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        renaming?.let { row ->
            var text by remember(row) { mutableStateOf(OwnedLabels.read(context,row.address.text) ?: "") }
            AlertDialog(onDismissRequest={ renaming=null },title={ Text(OwnedLabels.read(context,row.address.text) ?: row.label) },text={
                Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(row.address.text,fontFamily=FontFamily.Monospace,fontSize=12.sp)
                    OutlinedTextField(text,{ text=it.take(32) },label={ Text("Name (e.g. Miner 1)") },singleLine=true,modifier=Modifier.fillMaxWidth())
                    Text("Names stay on this phone. Addresses can't be deleted: they come from your recovery words and always belong to you. Empty ones are simply hidden.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },confirmButton={ Button(onClick={ OwnedLabels.write(context,row.address.text,text); labelsVersion++; renaming=null }) { Text("Save name") } },
            dismissButton={ OutlinedButton(onClick={ renaming=null; onShowAddress(row.address.text) }) { Text("Show QR & copy") } })
        }
        if(tab==0) Column {
            if(history.any { it.outcomeUnknown }) OutcomeUnknownNote()
            if(history.isEmpty()) Text(if(busy) "Loading activity…" else "No transactions yet",color=MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            history.forEach { item -> TransactionRow(item,names+rows.associate { row -> row.address.text to (OwnedLabels.read(context,row.address.text) ?: row.label) }) { onTransaction(item) } }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** Tabs between sections of a page (e.g. Activity | Addresses): plain labels with an underline, so they never look like action buttons. */
@Composable internal fun WalletTabs(labels: List<String>,selected: Int,accent: Color = MaterialTheme.colorScheme.primary,onSelect: (Int)->Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { index,label ->
                val on=index==selected
                Column(Modifier.weight(1f).clickable(onClickLabel=label) { onSelect(index) }.semantics { this.selected=on },horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(label,fontWeight=if(on) FontWeight.ExtraBold else FontWeight.SemiBold,fontSize=16.sp,
                        color=if(on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(vertical=12.dp))
                    Box(Modifier.fillMaxWidth(0.6f).height(3.dp).background(if(on) accent else Color.Transparent,RoundedCornerShape(2.dp)))
                }
            }
        }
        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
    }
}

internal class CoinPick(val icon: @Composable ()->Unit, val title: String, val amount: String, val value: String?, val onClick: ()->Unit)

/** "Send" / "Receive": choose a coin from a panel that slides up from the bottom, one clear row per coin with its balance. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun CoinPickerSheet(action: String, options: List<CoinPick>, onDismiss: ()->Unit, question: String? = null) {
    ModalBottomSheet(onDismissRequest=onDismiss,containerColor=MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start=20.dp,end=20.dp,bottom=20.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(action,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.ExtraBold)
            Text(question ?: if(action=="Send") "Which coin do you want to send?" else "Which coin do you want to receive?",
                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            options.forEachIndexed { index,option ->
                Surface(onClick=option.onClick,color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(16.dp),
                    modifier=Modifier.fillMaxWidth().testTag("coin-pick").semantics { contentDescription="$action ${option.title}" }) {
                    Row(Modifier.padding(vertical=12.dp,horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                        option.icon()
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                            Text(option.title,fontWeight=FontWeight.Bold,fontSize=16.sp,maxLines=1)
                            Text(option.amount+(option.value?.let { " · $it" } ?: ""),style=MaterialTheme.typography.bodyMedium,
                                color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        TwistIconView(TwistIcon.CHEVRON,MaterialTheme.colorScheme.onSurfaceVariant,18.dp)
                    }
                }
                if(index<options.lastIndex) HorizontalDivider(Modifier.padding(start=58.dp),color=MaterialTheme.colorScheme.outlineVariant)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick=onDismiss,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(14.dp)) { Text("Close") }
        }
    }
}
