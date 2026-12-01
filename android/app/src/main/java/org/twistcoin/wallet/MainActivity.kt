package org.twistcoin.wallet

import android.os.Bundle
import androidx.compose.ui.platform.testTag
import androidx.activity.compose.rememberLauncherForActivityResult
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager

import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel


import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onDestroy() { if(isFinishing) ScreenCapture.allowed=false; super.onDestroy() }
    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        ChainServerSettings.init(this)
        super.onCreate(savedInstanceState)
        setContent {
            TwistTheme {
                Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) { AppLockGate { WalletScreen() } }
            }
        }
    }
}
@Composable
fun WalletScreen(model: WalletViewModel = viewModel(), showToolsInitially: Boolean = false) {
    var page by rememberSaveable { mutableStateOf(if(showToolsInitially) "Watch" else "Wallet") }
    var addressTools by rememberSaveable { mutableStateOf(showToolsInitially) }
    var watchDetail by rememberSaveable { mutableStateOf(showToolsInitially) }
    var editWatched by remember { mutableStateOf<String?>(null) }
    val ownAddresses=remember(page,watchDetail) { ownedAddressSet(model.getApplication()) }
    val ownNames=remember(page,watchDetail) { ownedAddressNames(model.getApplication()) }
    val state by model.state.collectAsStateWithLifecycle()
    val transactionState by model.transaction.collectAsStateWithLifecycle()
    val savedAddresses by model.savedAddresses.collectAsStateWithLifecycle()
    val knownSnapshots by model.known.collectAsStateWithLifecycle()
    var portfolioRevision by remember { mutableStateOf(0) }
    var localWallet by remember { mutableStateOf(false) }
    var walletAction by remember { mutableStateOf<String?>(null) }
    var localReceive by remember { mutableStateOf(false) }
    var localNewReceive by remember { mutableStateOf(false) }
    var importedSend by remember { mutableStateOf<ImportedKeyEntry?>(null) }
    var receiveIsLocal by remember { mutableStateOf(false) }
    var sendWallet by remember { mutableStateOf(false) }
    var importKey by remember { mutableStateOf(false) }
    // Settings > Import a private key: choose the coin first.
    var importChooser by remember { mutableStateOf(false) }
    var manageAddresses by rememberSaveable { mutableStateOf(false) }
    var addTrackedAddress by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf(model.initialAddress) }
    var receive by rememberSaveable { mutableStateOf(false) }
    var receiveAddress by rememberSaveable { mutableStateOf<String?>(null) }
    var scanMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var sendRecipient by remember { mutableStateOf<String?>(null) }
    var consolidateWallet by remember { mutableStateOf(false) }
    var myWalletPage by rememberSaveable { mutableStateOf(false) }
    var coinPage by rememberSaveable { mutableStateOf<String?>(null) }
    var chainSend by remember { mutableStateOf<String?>(null) }
    var chainSendRecipient by remember { mutableStateOf<String?>(null) }
    var sweepOpen by remember { mutableStateOf(false) }
    var sweepChain by remember { mutableStateOf<Chain?>(null) }
    var chainSendKey by remember { mutableStateOf<ChainKeyEntry?>(null) }
    var chainSendKeyBalance by remember { mutableStateOf<Long?>(null) }
    var chainSendAmount by remember { mutableStateOf<String?>(null) }
    val appContext=model.getApplication<android.app.Application>()
    // When a Send screen opened: after a payment is sent, closing it goes to that coin's page to follow the payment.
    var sendOpenedAt by remember { mutableStateOf(0L) }
    fun showCoinAfterSend(key: String) {
        if(!LocalSends.sentSince(appContext,key,sendOpenedAt)) return
        page="Wallet"
        if(key=="TWIST") { coinPage=null; myWalletPage=true } else { myWalletPage=false; coinPage=key }
    }
    fun singleOwnedWallet(): Boolean = WalletVault(appContext).exists() && runCatching { ImportedKeyVault(appContext).entries().isEmpty() }.getOrDefault(false)
    fun startSend(recipient: String?) {
        sendRecipient=recipient
        if(singleOwnedWallet()) { importedSend=null; sendWallet=true } else walletAction="Send"
    }
    fun showOwnReceive() {
        val current=currentReceiveAddress(appContext)
        if(current!=null) { receiveAddress=current; receiveIsLocal=true; receive=true }
        else { localReceive=true; localNewReceive=false; localWallet=true }
    }
    fun startReceive() { if(singleOwnedWallet()) showOwnReceive() else walletAction="Receive" }
    val homeScanner = rememberLauncherForActivityResult(WalletScanContract()) { result ->
        val contents=result.contents ?: return@rememberLauncherForActivityResult
        val address=scannedAddress(contents)
        val link=if(address==null) parsePaymentLink(contents) else null
        when {
            address!=null -> startSend(address)
            link!=null && !ChainAccountStore(appContext).ready() -> android.widget.Toast.makeText(appContext,"This is a ${link.chain.title} address. Add Bitcoin & Bitcoin Cash on the home page first.",android.widget.Toast.LENGTH_LONG).show()
            link!=null -> { chainSendKey=null; chainSendRecipient=link.address; chainSendAmount=link.amount; chainSend=link.chain.name }
            else -> android.widget.Toast.makeText(appContext,"This QR code is not a TwistCoin, Bitcoin or Bitcoin Cash address.",android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val scanner = rememberLauncherForActivityResult(WalletScanContract()) { result ->
        if (result.contents == null) scanMessage = if (result.originalIntent?.getBooleanExtra(com.google.zxing.client.android.Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true) "Camera permission was not granted. You can still paste or type a public address." else "Scan cancelled. Address unchanged."
        result.contents?.let { contents ->
            val address = scannedWatchAddress(contents)
            if (address == null) {
                scanMessage = "This QR code is not a TwistCoin, Bitcoin or Bitcoin Cash address."
            } else {
                input = address
                receive = false
                scanMessage = "Address scanned. Tap Refresh to look it up."
            }
        }
    }
    val snapshot = state.snapshot
    var selectedTransaction by rememberSaveable { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val addressMatches = snapshot?.address?.text == runCatching { WatchAddress.parse(input).text }.getOrNull()
    val refresh = { keyboard?.hide(); model.refresh(input) }
    androidx.activity.compose.BackHandler(enabled=page=="Watch" && watchDetail) { watchDetail=false; model.refreshAll() }
    Scaffold(bottomBar={ NavigationBar(containerColor=MaterialTheme.colorScheme.surface) {
        listOf("Wallet" to TwistIcon.HOME,"Watch" to TwistIcon.EYE,"Settings" to TwistIcon.SETTINGS).forEach { (title,icon) ->
            val active=if(title=="Watch") TwistColors.Watch else MaterialTheme.colorScheme.primary
            val tint=if(page==title) active else MaterialTheme.colorScheme.onSurfaceVariant
            NavigationBarItem(selected=page==title,onClick={ if(title=="Watch" && page!="Watch") watchDetail=false; if(title=="Wallet") { myWalletPage=false; coinPage=null }; page=title },icon={ TwistIconView(icon,tint) },label={ Text(title,color=tint) },
                colors=NavigationBarItemDefaults.colors(indicatorColor=MaterialTheme.colorScheme.surfaceVariant))
        }
    } }) { insets ->
    if(page=="Settings") Column(Modifier.padding(insets).consumeWindowInsets(insets).safeDrawingPadding().verticalScroll(rememberScrollState())) {
        SettingsScreen({ manageAddresses=true },{ localWallet=true },{ importKey=true },{ importChooser=true })
    } else if(page=="Wallet") Box(Modifier.padding(insets).consumeWindowInsets(insets).safeDrawingPadding()) {
        key(portfolioRevision) { WalletPortfolioScreen(onWallet={ localWallet=true },onImport={ importKey=true },onSend={ startSend(null) },onReceive={ startReceive() },
            onScan={ runCatching { walletExternalLaunch { homeScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan an address to pay")
                .setBeepEnabled(false).setBarcodeImageEnabled(false).setOrientationLocked(false)
                .addExtra(com.google.zxing.client.android.Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false)) } } },
            onShowAddress={ address -> receiveAddress=address; receiveIsLocal=false; receive=true },
            onConsolidate={ consolidateWallet=true },walletPage=myWalletPage,onWalletPage={ myWalletPage=it },coinPage=coinPage,onCoinPage={ coinPage=it },onChainSend={ chainSendKey=null; chainSend=it },onSweep={ chain -> sweepChain=chain; sweepOpen=true },onImportedSend={ name,entry,balance -> chainSendKey=entry; chainSendKeyBalance=balance; chainSend=name }) }
    } else if(!watchDetail) Box(Modifier.padding(insets).consumeWindowInsets(insets).safeDrawingPadding()) {
        WatchListView(savedAddresses,knownSnapshots,snapshot,state.busy,ownAddresses,
            onTrack={ addTrackedAddress=true },
            onManage={ address -> editWatched=address },
            onRefresh={ model.refreshAll() },
            onOpen={ address -> input=address; receive=false; selectedTransaction=null; watchDetail=true; model.refresh(address) })
    } else LazyColumn(Modifier.testTag("wallet-content").fillMaxSize().padding(insets).consumeWindowInsets(insets)
        .then(if(MaterialTheme.colorScheme.background.luminance()>0.5f) Modifier.background(TwistColors.WatchGround) else Modifier).safeDrawingPadding().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val watchedName=savedAddresses.firstOrNull { it.address==snapshot?.address?.text }?.name
        item {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={ watchDetail=false; model.refreshAll() },modifier=Modifier.semantics { contentDescription="Back to watched addresses" }) { TwistIconView(TwistIcon.BACK,MaterialTheme.colorScheme.onSurface) }
                Column(Modifier.weight(1f)) {
                    Text(watchedName ?: "Watched address",style=MaterialTheme.typography.titleLarge,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                    Text("Watch only · not part of your wallet",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            NavButton(if(addressTools) "Hide address tools" else "Look up another address",TwistIcon.SEARCH,accent=TwistColors.Watch,arrow=!addressTools) { addressTools=!addressTools }
            if(addressTools) Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                if(savedAddresses.isNotEmpty()) {
                    Text("Choose a saved address",style=MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        items(savedAddresses,key={ it.address }) { entry ->
                            FilterChip(selected=runCatching { WatchAddress.parse(input).text }.getOrNull()==entry.address,
                                onClick={ input=entry.address; receive=false; selectedTransaction=null; keyboard?.hide(); model.refresh(entry.address) },
                                enabled=!state.busy,label={ Text(entry.name) })
                        }
                    }
                }
                NavButton("Saved addresses (${savedAddresses.size})",accent=TwistColors.Watch,enabled=!state.busy) { manageAddresses = true }
                OutlinedTextField(input, { input = it; scanMessage = null }, label = { Text("Public address (TWIST, BTC or BCH)") }, modifier = Modifier.fillMaxWidth(), enabled = !state.busy, maxLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { refresh() }))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { refresh() }, enabled = !state.busy) { Text(if (state.busy) "Refreshing…" else "Refresh") }
                    TextButton(onClick = {
                        keyboard?.hide()
                        scanMessage = null
                        runCatching { walletExternalLaunch { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("Scan a public address")
                            .setBeepEnabled(false).setBarcodeImageEnabled(false).setOrientationLocked(false)
                            .addExtra(com.google.zxing.client.android.Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false)) } }.onFailure { scanMessage="Camera unavailable. You can paste a public address." }
                    }, enabled = !state.busy) { QrScanIcon(); Spacer(Modifier.width(8.dp)); Text("Scan address QR") }
                }
                scanMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (snapshot != null && !addressMatches) Text("Tap Refresh to load the edited address. The result below belongs to the previously loaded address.", style = MaterialTheme.typography.bodySmall)
            }
        }
        state.error?.let { message -> item { Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) { Text(message + if (snapshot != null) "\nShowing the previous result below." else "", Modifier.padding(16.dp)) } } }
        item {
            Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface,contentColor=MaterialTheme.colorScheme.onSurface),border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (state.saved && snapshot != null) "Saved confirmed balance" else if (state.error != null && snapshot != null) "Previous confirmed balance · update failed" else "Confirmed balance",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(snapshot?.let { formatTwistShort(it.confirmedWisps) + " " + WatchAddress.unit(it.address.text) } ?: "—", style = MaterialTheme.typography.headlineMedium,fontWeight=androidx.compose.ui.text.font.FontWeight.ExtraBold)
                    snapshot?.let {
                        Text(shortAddress(it.address.text),fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        val pending = it.pendingWisps
                        if (pending != null && pending != 0L) Text("Not confirmed yet: ${if(pending>0) "+" else "−"}${formatTwistShort(Math.abs(pending))} ${WatchAddress.unit(it.address.text)}")
                        if(it.history.any { tx -> tx.coinbase==true && tx.confirmations<100 }) Text("Includes mining rewards still maturing (100 blocks)", style = MaterialTheme.typography.bodySmall)
                        if (state.saved) Text("Saved result · waiting for a live update.", style = MaterialTheme.typography.bodySmall)
                        Text("Updated ${DateText.dateTime(it.refreshedAt)} · block ${it.tip} · ${it.txCount} transactions", style = MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.fillMaxWidth().padding(top=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        WatchAction("Show QR",TwistIcon.SCAN,snapshot != null && addressMatches && !state.busy,Modifier.weight(1f)) { receiveAddress=snapshot?.address?.text; receiveIsLocal=false; receive = true }
                        WatchAction("Copy",TwistIcon.COPY,snapshot != null,Modifier.weight(1f)) { snapshot?.let { clipboard.setText(AnnotatedString(it.address.text)); android.widget.Toast.makeText(appContext,"Address copied",android.widget.Toast.LENGTH_SHORT).show() } }
                        WatchAction(if(state.busy) "…" else "Update",TwistIcon.REFRESH,!state.busy,Modifier.weight(1f)) { refresh() }
                    }
                    NavButton(if(watchedName==null) "Save this address" else "Rename or remove",if(watchedName==null) TwistIcon.PLUS else TwistIcon.EDIT,accent=TwistColors.Watch,enabled=!state.busy,modifier=Modifier.fillMaxWidth()) { if(watchedName==null) manageAddresses = true else editWatched = snapshot?.address?.text }
                    if(snapshot!=null && snapshot.address.text in ownAddresses) Text("This address belongs to your wallet. Its coins are already counted there.",style=MaterialTheme.typography.bodySmall,color=TwistColors.Watch)
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        snapshot?.let { wallet ->
            item {
                SectionHeader("Transactions",accent=TwistColors.Watch)
                Text("${wallet.offset + if (wallet.history.isEmpty()) 0 else 1}–${wallet.offset + wallet.history.size} of ${wallet.txCount}", style = MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if (wallet.offset > 0) NavButton("Latest transactions",TwistIcon.BACK,accent=TwistColors.Watch,enabled=!state.busy,arrow=false) { model.refresh(wallet.address.text) }
                if (wallet.history.isEmpty()) Text("No transactions on this page.")
            }
            items(wallet.history,key = { it.txid }) { tx ->
                TransactionRow(tx,ownNames,self=wallet.address.text,unit=WatchAddress.chainOf(wallet.address.text)?.symbol,onClick={ selectedTransaction=tx.txid; model.openTransaction(tx.txid,wallet.address) })
            }
            if(wallet.txCount>10) item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    NavButton("Newer",TwistIcon.BACK,accent=TwistColors.Watch,enabled=!state.busy && wallet.offset > 0,arrow=false) { model.refresh(wallet.address.text,(wallet.offset-10).coerceAtLeast(0)) }
                    NavButton("Older",accent=TwistColors.Watch,enabled=!state.busy && wallet.offset + wallet.history.size < wallet.txCount) { model.refresh(wallet.address.text,wallet.offset+10) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    }
    if (localWallet) LocalWalletDialog(onAddress = { address -> input = address; receiveAddress=address; receiveIsLocal=true; receive=true; model.refresh(address) }, onClose = { portfolioRevision++; localWallet = false; localReceive=false; localNewReceive=false },onSend={ localWallet=false; localReceive=false; localNewReceive=false; importedSend=null; sendWallet=true },initialReceive=localReceive,initialNewReceive=localNewReceive)
    if (consolidateWallet) LaunchedEffect(Unit) { sendOpenedAt=System.currentTimeMillis() }
    if (consolidateWallet) WalletSendDialog(onClose={ portfolioRevision++; showCoinAfterSend("TWIST"); consolidateWallet=false },broadcastEnabled=true,consolidate=true)
    if(sweepOpen) SweepKeyScreen(PriceService.cached(appContext,FiatPreference.read(appContext)),sweepChain) { portfolioRevision++; sweepOpen=false; sweepChain=null }
    if(importChooser) CoinPickerSheet("Import a private key",question="Which coin is the key for?",onDismiss={ importChooser=false },options=listOf(
        CoinPick({ TwistLogo(40.dp) },"TwistCoin","Import a key to spend from it",null) { importChooser=false; importKey=true },
        CoinPick({ CoinIcon(Chain.BTC) },"Bitcoin","Sweep or import a paper wallet",null) { importChooser=false; sweepChain=Chain.BTC; sweepOpen=true },
        CoinPick({ CoinIcon(Chain.BCH) },"Bitcoin Cash","Sweep or import a paper wallet",null) { importChooser=false; sweepChain=Chain.BCH; sweepOpen=true }))
    chainSend?.let { name -> Chain.values().firstOrNull { it.name==name } }?.let { chain ->
        LaunchedEffect(chain) { sendOpenedAt=System.currentTimeMillis() }
        ChainSendScreen(chain,PriceService.cached(appContext,FiatPreference.read(appContext)),chainSendRecipient,chainSendAmount,chainSendKey,chainSendKeyBalance) {
            portfolioRevision++; showCoinAfterSend(chain.name); chainSend=null; chainSendRecipient=null; chainSendAmount=null; chainSendKey=null; chainSendKeyBalance=null }
    }
    if (sendWallet) LaunchedEffect(Unit) { sendOpenedAt=System.currentTimeMillis() }
    if (sendWallet) WalletSendDialog(onClose={ portfolioRevision++; showCoinAfterSend("TWIST"); sendWallet=false; importedSend=null; sendRecipient=null },broadcastEnabled=true,imported=importedSend,initialRecipient=sendRecipient)
    if(importKey) ImportedKeyDialog({ address,name -> model.getApplication<android.app.Application>().getSharedPreferences("owned-wallet-labels",android.content.Context.MODE_PRIVATE).edit().putString(address,name).apply(); null },
        onView={ address -> page="Watch"; watchDetail=true; input=address; receive=false; selectedTransaction=null; keyboard?.hide(); model.refresh(address) },
        onClose={ portfolioRevision++; importKey=false },
        onSend={ entry -> importKey=false; sendRecipient=null; importedSend=entry; sendWallet=true })
    editWatched?.let { address ->
        val entry=savedAddresses.firstOrNull { it.address==address }
        if(entry==null) editWatched=null else EditWatchedDialog(entry,
            onRename={ name -> model.saveAddress(address,name) },
            onRemove={ model.removeAddress(address); editWatched=null; watchDetail=false; model.refreshAll() },
            onClose={ editWatched=null })
    }
    if (addTrackedAddress) AddTrackedAddressDialog(model::saveAddress,
        onSelect={ address -> page="Watch"; watchDetail=true; input=address; receive=false; selectedTransaction=null; addTrackedAddress=false; keyboard?.hide(); model.refresh(address) },
        onClose={ addTrackedAddress=false })
    if (manageAddresses) SavedAddressesDialog(savedAddresses,input,model::saveAddress,model::removeAddress,
        onSelect = { address -> page="Watch"; watchDetail=true; input = address; selectedTransaction = null; receive = false; manageAddresses = false; keyboard?.hide(); model.refresh(address) },
        onClose = { manageAddresses = false })
    snapshot?.let { wallet ->
        wallet.history.firstOrNull { it.txid == selectedTransaction }?.let { item ->
            val watchedChain = WatchAddress.chainOf(wallet.address.text)
            if (watchedChain != null) ChainTransactionDialog(watchedChain, item, wallet.tip, setOf(wallet.address.scriptHex)) { selectedTransaction = null; model.closeTransaction() }
            else TransactionDetailsDialog(item, wallet, state.saved, transactionState,
                onRetry = { model.openTransaction(item.txid,wallet.address) },
                onClose = { selectedTransaction = null; model.closeTransaction() })
        }
    }
    walletAction?.let { action -> WalletActionPicker(action,onSelect={ entry ->
        walletAction=null
        if(action=="Send") { if(entry==null && !WalletVault(model.getApplication()).exists()) localWallet=true else { importedSend=entry; sendWallet=true } }
        else if(entry!=null) { receiveAddress=entry.address; receiveIsLocal=false; receive=true }
        else if(WalletVault(appContext).exists()) showOwnReceive()
        else { localReceive=true; localNewReceive=false; localWallet=true }
    },onClose={ walletAction=null }) }
    if(receive) receiveAddress?.let { address -> ReceiveAddressDialog(address,onClose={ receive=false },onNewAddress=if(receiveIsLocal) ({
        // A new receiving address only needs the public keys already on the phone, so no unlock. If the wallet still
        // needs its history check after a restore, fall back to the unlock flow, which explains what to do.
        val fresh=PublicAccountStore(appContext).read()?.let { account -> runCatching { WalletAddressManager.reserve(appContext,account,0).second.text }.getOrNull() }
        if(fresh!=null) receiveAddress=fresh else { receive=false; localReceive=true; localNewReceive=true; localWallet=true }
    }) else null,onImport={ receive=false; importKey=true }) }
}













@Composable
internal fun ReceiveAddressDialog(address: String, onClose: () -> Unit, onNewAddress: (() -> Unit)? = null, onImport: (() -> Unit)? = null,
    title: String = "Receive TWIST", icon: (@Composable () -> Unit)? = null) {
    require(runCatching { TwistAddress.parse(address) }.isSuccess || Chain.values().any { runCatching { ChainAddress.parse(it,address) }.isSuccess }) { "Not a supported address" }
    val clipboard=LocalClipboardManager.current
    var copied by remember(address) { mutableStateOf(false) }
    val bitmap = remember(address) {
        val matrix = PublicAddressQr.encodeText(address)
        Bitmap.createBitmap(512,512,Bitmap.Config.ARGB_8888).also { image ->
            val pixels = IntArray(512*512) { index -> if (matrix[index%512,index/512]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
            image.setPixels(pixels,0,512,0,0,512,512)
        }.asImageBitmap()
    }
    val shareContext=androidx.compose.ui.platform.LocalContext.current
    val shape=androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    AlertDialog(onDismissRequest = { onClose() },
        title = {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
                if(icon!=null) icon() else TwistLogo(28.dp); Spacer(Modifier.width(10.dp))
                Text(title,fontWeight=androidx.compose.ui.text.font.FontWeight.ExtraBold)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(color=Color.White,shape=androidx.compose.foundation.shape.RoundedCornerShape(20.dp),border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
                    Image(bitmap,"Receiving address QR code",Modifier.padding(10.dp).size(190.dp))
                }
                Surface(color=Color.White,shape=shape,border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),modifier=Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(start=12.dp,top=8.dp,bottom=8.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(address,fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace,fontSize=13.sp,color=Color(0xFF12161C),modifier=Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Surface(onClick={ clipboard.setText(AnnotatedString(address)); copied=true },color=solidInk(),shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                            modifier=Modifier.size(46.dp).semantics { contentDescription="Copy address" }) {
                            Box(contentAlignment=Alignment.Center) { TwistIconView(TwistIcon.COPY,Color.White,22.dp) }
                        }
                    }
                }
                if(copied) Text("Address copied",color=MaterialTheme.colorScheme.primary,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold,style=MaterialTheme.typography.bodySmall)
                onNewAddress?.let { action -> SolidButton("New address",TwistIcon.PLUS,background=TwistColors.Accent,modifier=Modifier.fillMaxWidth(),onClick=action) }
                SolidButton("Share address",TwistIcon.SHARE,modifier=Modifier.fillMaxWidth()) {
                    val send=android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT,address)
                    runCatching { shareContext.startActivity(android.content.Intent.createChooser(send,"Share address")) }
                }
                onImport?.let { action -> NavButton("Import a private key",TwistIcon.KEY,modifier=Modifier.fillMaxWidth(),onClick=action) }
                OutlinedButton(onClick = { onClose() },shape=shape,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("Close",fontWeight=androidx.compose.ui.text.font.FontWeight.Bold) }
            }
        },
        confirmButton = {})
}

/** The latest receiving address already issued by My wallet. Public data only; never issues a new address. */
internal fun currentReceiveAddress(context: android.content.Context): String? = runCatching {
    val account=PublicAccountStore(context).read() ?: return@runCatching null
    val indices=AddressIndexStore(context,account.walletId).read()
    if(indices.discoveryRequired || indices.receive<=0) null else account.address(0,indices.receive-1).text
}.getOrNull()

/** The Watch tab's main screen: every tracked public address with its last known balance. */
@Composable private fun WatchListView(saved: List<WatchedAddress>, known: Map<String,WalletSnapshot>, current: WalletSnapshot?, busy: Boolean, own: Set<String>,
    onTrack: ()->Unit, onManage: (String)->Unit, onRefresh: ()->Unit, onOpen: (String)->Unit) {
    LaunchedEffect(saved) { onRefresh() }
    val ground=if(MaterialTheme.colorScheme.background.luminance()>0.5f) TwistColors.WatchGround else MaterialTheme.colorScheme.background
    Column(Modifier.testTag("watch-list").fillMaxSize().background(ground).verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Surface(color=TwistColors.Watch,shape=androidx.compose.foundation.shape.RoundedCornerShape(10.dp),modifier=Modifier.size(34.dp)) {
                Box(contentAlignment=Alignment.Center) { TwistIconView(TwistIcon.EYE,Color.White,20.dp) }
            }
            Text("Watch",fontSize=26.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.ExtraBold)
            Spacer(Modifier.weight(1f))
            OutlinedIconButton(onClick=onRefresh,modifier=Modifier.semantics { contentDescription="Update watched balances" }) { TwistIconView(TwistIcon.REFRESH,MaterialTheme.colorScheme.onSurface,20.dp) }
        }
        Text("Public addresses you track. Not part of your wallet.",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
        val rows=if(saved.isNotEmpty()) saved.map { it.name to it.address } else listOfNotNull(current?.let { "Recently viewed" to it.address.text })
        val context=androidx.compose.ui.platform.LocalContext.current
        val prices=remember(known) { PriceService.cached(context,FiatPreference.read(context)) }
        // Grouped by coin, each group headed by the coin, how many addresses and their total; cards carry a thin coin-coloured edge.
        val groups=rows.groupBy { WatchAddress.chainOf(it.second) }.toList().sortedBy { (chain,_) -> chain?.ordinal?.plus(1) ?: 0 }
        groups.forEach { (chain,members) ->
            val tint=coinColor(chain)
            val total=members.sumOf { (_,address) -> (known[address] ?: current?.takeIf { it.address.text==address })?.confirmedWisps ?: 0L }
            Surface(color=tint.copy(alpha=0.10f),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth().padding(top=4.dp)) {
                Row(Modifier.padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(chain==null) TwistLogo(28.dp) else CoinIcon(chain,28.dp)
                    Column(Modifier.weight(1f)) {
                        Text(chain?.title ?: "TwistCoin",fontWeight=androidx.compose.ui.text.font.FontWeight.ExtraBold)
                        Text("${members.size} ${if(members.size==1) "address" else "addresses"}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment=Alignment.End) {
                        Text(if(chain==null) formatTwistRounded(total)+" TWIST" else formatTwistShort(total)+" "+chain.symbol,fontWeight=androidx.compose.ui.text.font.FontWeight.ExtraBold)
                        chain?.let { c -> PriceService.value(prices,c,total)?.let { Text(PriceService.format(prices!!.currency,it),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) } }
                    }
                }
            }
            members.forEach { (name,address) ->
            val snap=known[address] ?: current?.takeIf { it.address.text==address }
            Surface(onClick={ onOpen(address) },color=MaterialTheme.colorScheme.surface,shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),modifier=Modifier.fillMaxWidth().testTag("watch-card")) {
                Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(5.dp).fillMaxHeight().background(tint.copy(alpha=0.85f)))
                Row(Modifier.padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            Text(name,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                            if(address in own) Surface(color=MaterialTheme.colorScheme.primaryContainer,shape=androidx.compose.foundation.shape.RoundedCornerShape(6.dp)) {
                                Text("In your wallet",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary,modifier=Modifier.padding(horizontal=6.dp,vertical=2.dp))
                            }
                        }
                        Text(shortAddress(address.substringAfter(':')),fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment=Alignment.End) {
                        Text(snap?.let { formatWatchAmount(address,it.confirmedWisps) } ?: "—",fontWeight=androidx.compose.ui.text.font.FontWeight.ExtraBold)
                        snap?.let { Text("${it.txCount} transactions",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    TwistIconView(TwistIcon.CHEVRON,MaterialTheme.colorScheme.onSurfaceVariant,18.dp)
                }
                }
            }
            }
        }
        if(rows.isEmpty()) Text("Nothing tracked yet. Add a miner payout or paper-wallet address to follow its balance.",color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        OutlinedButton(onClick=onTrack,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            colors=ButtonDefaults.outlinedButtonColors(contentColor=TwistColors.Watch)) { TwistIconView(TwistIcon.PLUS,TwistColors.Watch,18.dp); Spacer(Modifier.width(8.dp)); Text("Track an address",fontWeight=androidx.compose.ui.text.font.FontWeight.Bold) }
        if(saved.any { it.address in own }) Text("Addresses marked In your wallet belong to your own wallet and are already counted there. Open one and choose Rename or remove if you don't need it here.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Every address this phone's own wallets control: issued recovery-word addresses and imported keys. Public data only. */
internal fun ownedAddressSet(context: android.content.Context): Set<String> = runCatching {
    val account=PublicAccountStore(context).read()
    val hd=account?.let { a -> val i=AddressIndexStore(context,a.walletId).read()
        (0 until maxOf(1,i.receive)).map { a.address(0,it).text }+(0 until i.change).map { a.address(1,it).text } } ?: emptyList()
    (hd+ImportedKeyVault(context).entries().map { it.address }).toSet()
}.getOrDefault(emptySet()) + ownedChainAddresses(context) + runCatching {
    // Imported Bitcoin / Bitcoin Cash keys: every address each key controls on both coins.
    ChainKeyVault(context).entries().flatMap { e -> Chain.values().flatMap { c -> e.sources(c).map { it.address.text } } }
}.getOrDefault(emptyList())

/**
 * This wallet's Bitcoin and Bitcoin Cash addresses (from the saved public keys, no unlock): every used receiving address
 * plus the next 20 unused ones, and every change address used so far. Public data only.
 */
internal fun ownedChainAddresses(context: android.content.Context): List<String> = runCatching {
    val store=ChainAccountStore(context)
    Chain.values().flatMap { chain ->
        val account=store.read(chain) ?: return@flatMap emptyList<String>()
        val cached=ChainCache.read(context,chain)
        val receive=(maxOf(cached?.nextReceive ?: 0,ChainReceiveIndex.issued(context,chain))+20).coerceAtMost(5000)
        val change=((cached?.nextChange ?: 0)+1).coerceAtMost(500)
        // Deriving addresses is slow-ish, so the list is worked out once per wallet and size and then reused.
        val key="${chain.name}:${account.encode()}:$receive:$change"
        synchronized(ownedChainCache) { ownedChainCache.getOrPut(key) {
            (0 until receive).map { account.address(0,it).text }+(0 until change).map { account.address(1,it).text } } }
    }
}.getOrDefault(emptyList())
private val ownedChainCache=HashMap<String,List<String>>()

/** Names for this phone's own addresses (custom names first, otherwise "Address N" / "Change N" / "Imported wallet"). Public data only. */
internal fun ownedAddressNames(context: android.content.Context): Map<String,String> = runCatching {
    val names=LinkedHashMap<String,String>()
    PublicAccountStore(context).read()?.let { a -> val i=AddressIndexStore(context,a.walletId).read()
        (0 until maxOf(1,i.receive)).forEach { n -> val t=a.address(0,n).text; names[t]=OwnedLabels.read(context,t) ?: "Address ${n+1}" }
        (0 until i.change).forEach { n -> val t=a.address(1,n).text; names[t]=OwnedLabels.read(context,t) ?: "Change ${n+1}" } }
    ImportedKeyVault(context).entries().forEach { names[it.address]=OwnedLabels.read(context,it.address) ?: "Imported wallet" }
    names as Map<String,String>
}.getOrDefault(emptyMap())

/** Rename one watched address, or remove its bookmark after confirmation. Nothing is ever sent from Watch. */
@Composable private fun EditWatchedDialog(entry: WatchedAddress, onRename: (String)->String?, onRemove: ()->Unit, onClose: ()->Unit) {
    var name by remember(entry) { mutableStateOf(entry.name) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest=onClose,title={ Text(if(confirmRemove) "Remove from Watch?" else entry.name) },text={
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(confirmRemove) Text("This only removes the bookmark from this phone. Nothing is sent and no coins are affected. You can add it again any time.")
            else {
                Text(entry.address,fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(name,{ name=it.take(40); error=null },label={ Text("Name") },singleLine=true,modifier=Modifier.fillMaxWidth())
                error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                TextButton(onClick={ confirmRemove=true }) { Text("Remove from Watch",color=MaterialTheme.colorScheme.error) }
            }
        }
    },confirmButton={
        if(confirmRemove) Button(onClick=onRemove,colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error)) { Text("Remove") }
        else Button(onClick={ val failure=onRename(name); if(failure==null) onClose() else error=failure },colors=ButtonDefaults.buttonColors(containerColor=TwistColors.Watch,contentColor=Color.White)) { Text("Save name") }
    },dismissButton={ TextButton(onClick={ if(confirmRemove) confirmRemove=false else onClose() }) { Text("Cancel") } })
}

/** A solid action tile for the Watch detail card (icon above label). */
@Composable private fun WatchAction(label: String,icon: TwistIcon,enabled: Boolean,modifier: Modifier,onClick: ()->Unit) {
    Surface(onClick=onClick,enabled=enabled,color=if(enabled) TwistColors.Watch else TwistColors.Watch.copy(alpha=0.35f),contentColor=Color.White,
        shape=androidx.compose.foundation.shape.RoundedCornerShape(14.dp),modifier=modifier.heightIn(min=58.dp)) {
        Column(Modifier.padding(vertical=9.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)) {
            TwistIconView(icon,Color.White,20.dp)
            Text(label,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold,fontSize=13.sp,maxLines=1)
        }
    }
}
