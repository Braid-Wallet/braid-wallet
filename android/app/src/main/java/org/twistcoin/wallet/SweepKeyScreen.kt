package org.twistcoin.wallet

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Per-chain state of a sweep on screen. */
private data class SweepCard(val found: SweepFound? = null, val plan: SweepPlan? = null, val error: String? = null,
    val result: ChainSendResult? = null, val busy: Boolean = false)

/**
 * Sweep a Bitcoin / Bitcoin Cash private key (paper wallet) into this wallet. The key is held in memory only while this
 * screen is open, and screenshots are blocked unless the user allowed screen capture. One key can hold both coins
 * (keys made before August 2017 hold the same amount of Bitcoin Cash too), so both are checked.
 */
/**
 * Sweep or import a Bitcoin-format private key. With [only] set (chosen from the coin picker or a coin's own page) just
 * that coin is checked; otherwise the key is checked on both Bitcoin and Bitcoin Cash, as the same key works on both.
 */
@Composable internal fun SweepKeyScreen(prices: Prices?, only: Chain? = null, onClose: ()->Unit) {
    val chains=only?.let { listOf(it) } ?: Chain.values().toList()
    val coinName=only?.title ?: "Bitcoin or Bitcoin Cash"
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val clipboard=LocalClipboardManager.current
    var input by remember { mutableStateOf("") }
    var showInput by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf<SweepKey?>(null) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val cards=remember { mutableStateMapOf<Chain,SweepCard>() }
    val ready=remember { ChainAccountStore(context).ready() }
    // "Keep in the app" (import): the key is saved encrypted and can be spent from directly, no sweep payment needed.
    var keepName by remember { mutableStateOf("Paper wallet") }
    // A password-protected Verso card (2014) waiting for its password. Memory only.
    var verso by remember { mutableStateOf<VersoCard.Parsed?>(null) }
    var versoPassword by remember { mutableStateOf("") }
    var versoShow by remember { mutableStateOf(false) }
    var versoTries by remember { mutableStateOf(0) }
    var versoBusy by remember { mutableStateOf(false) }
    var kept by remember { mutableStateOf(false) }
    var keeping by remember { mutableStateOf(false) }
    val keepUnlock=rememberLauncherForActivityResult(WalletCredentialContract()) { r ->
        val k=key
        if(r.resultCode!=Activity.RESULT_OK || k==null) { keeping=false; message="Phone unlock cancelled. The key was not saved." }
        else scope.launch {
            try { withContext(Dispatchers.IO) { ChainKeyVault(context).import(k,keepName) }; kept=true; message=null }
            catch(c: CancellationException) { throw c }
            catch(e: Exception) { message=when {
                e.message?.contains("already")==true -> "This key is already in the app."
                e.message?.contains("up to")==true -> e.message
                e.message==ChainKeyVault.LOCK_CHANGED -> ChainKeyVault.LOCK_CHANGED
                else -> "Could not save the key. Nothing was changed. Try again." } }
            finally { keeping=false }
        }
    }
    fun keepInApp() {
        val keyguard=context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        @Suppress("DEPRECATION")
        val intent=keyguard.createConfirmDeviceCredentialIntent("Unlock Braid Wallet","Unlock to keep this private key in the app") ?: run { message="Set a phone screen lock first."; return }
        keeping=true
        runCatching { walletExternalLaunch { keepUnlock.launch(intent) } }.onFailure { keeping=false; message="Phone unlock could not open." }
    }
    DisposableEffect(Unit) { onDispose { key?.close(); key=null } }
    fun anyBusy() = checking || keeping || cards.values.any { it.busy }
    fun fiat(chain: Chain, sats: Long) = PriceService.value(prices,chain,sats)?.let { PriceService.format(prices!!.currency,it) }

    /** Looks up both coins for the key in memory and plans a sweep at the Standard fee. Public data only. */
    fun lookup(k: SweepKey) {
        cards.clear(); checking=true
        scope.launch {
            try {
                chains.map { chain -> chain to async(Dispatchers.IO) { runCatching {
                    val sources=k.sources(chain)
                    val account=ChainAccountStore(context).read(chain)!!
                    val destination=account.address(0,(ChainCache.read(context,chain)?.nextReceive ?: 0).coerceIn(0,KeySweep.DESTINATION_SEARCH))
                    ChainNetwork.read(chain) { call ->
                        val found=KeySweep.find(chain,sources,call)
                        val plan=if(found.coins.isEmpty()) null else runCatching { KeySweep.plan(found,destination,ChainSpend.feeRates(chain,call).first,SystemClock.elapsedRealtime()) }.getOrNull()
                        SweepCard(found,plan,if(found.coins.isNotEmpty() && plan==null) "The amount on this key is too small to cover the ${chain.title} network fee." else null)
                    }
                }.getOrElse { SweepCard(error="Could not check ${chain.title} right now. Try again in a moment.") } } }
                    .forEach { (chain,job) -> cards[chain]=job.await() }
            } catch(c: CancellationException) { throw c } finally { checking=false }
        }
    }
    fun check() {
        VersoCard.parse(input.trim())?.let { card ->
            key?.close(); key=null; cards.clear(); kept=false
            verso=card; versoPassword=""; versoTries=0; input=""; message=null; return }
        val parsed=try { SweepKey.parse(input.trim()) } catch(error: IllegalArgumentException) { message=error.message; input=""; return }
        kept=false
        key?.close(); key=parsed; input=""; message=null
        lookup(parsed)
    }
    fun sweep(chain: Chain) {
        val card=cards[chain] ?: return; val plan=card.plan ?: return; val k=key ?: return
        if(SystemClock.elapsedRealtime()-plan.createdAt>ChainSpend.REVIEW_LIFETIME_MS) { cards[chain]=card.copy(error="This check is more than 2 minutes old. Tap Check again first."); return }
        cards[chain]=card.copy(busy=true,error=null)
        scope.launch {
            val outcome=try { Result.success(withContext(Dispatchers.IO) { KeySweep.sweep(context,plan,k,SystemClock.elapsedRealtime()) }) }
                catch(c: CancellationException) { throw c } catch(e: Exception) { Result.failure<ChainSendResult>(e) }
            cards[chain]=outcome.fold({ cards[chain]!!.copy(result=it,busy=false) },
                { e -> cards[chain]!!.copy(busy=false,error="Nothing was sent. "+when {
                    e.message?.contains("expired")==true -> "The check is more than 2 minutes old. Tap Check again."
                    e.message?.contains("changed")==true -> "The key's balance changed. Tap Check again."
                    e.message?.contains("server could be reached")==true -> "Could not reach a ${chain.title} server. Check your connection and try again."
                    else -> "Tap Check again and retry." }) })
        }
    }
    val scanner=rememberLauncherForActivityResult(WalletScanContract()) { r ->
        // A scanned key is checked straight away (no extra tap), including when scanning another key from the results.
        r.contents?.let { raw ->
            val text=raw.trim()
            // Strip "bitcoin:…?…" wrapping only; a Verso card's text may itself contain "?".
            input=if(text.startsWith("bitcoin:") || text.startsWith("bitcoincash:")) text.substringAfter(':').substringBefore('?') else text
            message=null; check() }
            ?: run { message="Scan cancelled or camera unavailable. You can type the key instead." }
    }

    Dialog(onDismissRequest={ if(!anyBusy()) onClose() },properties=DialogProperties(usePlatformDefaultWidth=false,securePolicy=ScreenCapture.policy)) {
        Surface(Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.92f).testTag("sweep-screen"),shape=RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    chains.forEach { CoinIcon(it,28.dp); Spacer(Modifier.width(4.dp)) }; Spacer(Modifier.width(6.dp))
                    Text(if(only!=null) "Import ${only.title} key" else "Sweep or import a key",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                }
                Text("Check a $coinName private key (for example a paper wallet). Then either sweep it (move everything into this wallet in one payment, key not saved) or keep it in the app to spend from directly.",
                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(!ready) Surface(color=MaterialTheme.colorScheme.errorContainer,shape=RoundedCornerShape(14.dp)) {
                    Text("Add Bitcoin & Bitcoin Cash on the home page first, so the coins have somewhere to go.",Modifier.padding(12.dp),color=MaterialTheme.colorScheme.onErrorContainer)
                } else if(verso!=null) {
                    val card=verso!!
                    Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            Text("Verso card",fontWeight=FontWeight.Bold)
                            Text("Address ${card.address}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            if(card.kind==VersoCard.Kind.Gold) Text("This is a Verso Gold card. Gold cards also needed a piece of the key kept on Verso's server, which no longer exists, so it can't be unlocked here.",
                                color=MaterialTheme.colorScheme.error)
                            else {
                                Text("Its key is locked with the password chosen when the card was ordered. Enter it to unlock the card. Each try is checked here on your phone against the card's address; nothing is sent anywhere.",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedTextField(versoPassword,{ versoPassword=it; message=null },label={ Text("Card password") },singleLine=true,enabled=!versoBusy,
                                    modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),
                                    visualTransformation=if(versoShow) VisualTransformation.None else PasswordVisualTransformation(),
                                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false))
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                                    NavButton(if(versoShow) "Hide" else "Show",TwistIcon.KEY,arrow=false,enabled=!versoBusy) { versoShow=!versoShow }
                                    if(versoTries>0) Text("$versoTries ${if(versoTries==1) "try" else "tries"}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Button(onClick={
                                    val tryPassword=versoPassword; versoBusy=true
                                    scope.launch {
                                        val unlocked=try { withContext(Dispatchers.Default) { VersoCard.unlock(card,tryPassword) } } catch(c: CancellationException) { throw c } catch(e: Exception) { null }
                                        versoBusy=false
                                        if(unlocked!=null) { verso=null; versoPassword=""; kept=false; key?.close(); key=unlocked; message=null; lookup(unlocked) }
                                        else { versoTries++; message="That password doesn't unlock this card. Check capitals and spaces, then try another." }
                                    }
                                },enabled=!versoBusy && versoPassword.isNotEmpty(),modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),shape=RoundedCornerShape(14.dp)) {
                                    if(versoBusy) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp) else Text("Unlock card",fontWeight=FontWeight.Bold) }
                            }
                            NavButton("Use a different key",TwistIcon.SCAN,modifier=Modifier.fillMaxWidth(),arrow=false,enabled=!versoBusy) { verso=null; versoPassword=""; message=null }
                        }
                    }
                } else if(key==null || cards.isEmpty() && !checking) {
                    SolidButton("Scan QR code",TwistIcon.SCAN,modifier=Modifier.fillMaxWidth(),enabled=!checking) {
                        runCatching { walletExternalLaunch { scanner.launch(PrivateKeyCaptureActivity.options("Scan a $coinName private key")) } }
                            .onFailure { message="Camera unavailable. You can type the key instead." }
                    }
                    OutlinedTextField(input,{ input=it; message=null },label={ Text("Private key (starts with 5, K or L)") },singleLine=true,enabled=!checking,
                        modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),
                        visualTransformation=if(showInput) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false))
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        NavButton("Paste",TwistIcon.COPY,modifier=Modifier.weight(1f),arrow=false,enabled=!checking) {
                            // Take the key off the clipboard once pasted, so other apps cannot read it later.
                            clipboard.getText()?.text?.let { input=it.trim(); message=null; clipboard.setText(androidx.compose.ui.text.AnnotatedString("")) } }
                        NavButton(if(showInput) "Hide" else "Show",TwistIcon.KEY,modifier=Modifier.weight(1f),arrow=false,enabled=!checking) { showInput=!showInput }
                    }
                    Button(onClick={ check() },enabled=!checking && input.isNotBlank(),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(16.dp)) {
                        Text("Check balance",fontWeight=FontWeight.Bold) }
                }
                if(checking) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp); Text("Checking Bitcoin and Bitcoin Cash…") }
                chains.forEach { chain -> cards[chain]?.let { card -> SweepChainCard(chain,card,::fiat) { sweep(chain) } } }
                if(key!=null && cards.isNotEmpty() && cards.values.none { it.result!=null }) Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("Or keep this key in the app",fontWeight=FontWeight.Bold)
                        if(kept) Text("Saved. It is listed under Imported keys on the Bitcoin and Bitcoin Cash pages, ready to spend. Keep the paper wallet: your recovery words do not back this key up.",
                            color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.SemiBold)
                        else {
                            Text("No payment needed: the coins stay on the key and you can spend them straight away. The key is stored encrypted and needs your phone unlock to spend. Your recovery words do not back it up, so keep the paper wallet.",
                                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            OutlinedTextField(keepName,{ keepName=it.take(40) },label={ Text("Name") },singleLine=true,enabled=!anyBusy(),modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp))
                            Button(onClick={ keepInApp() },enabled=!anyBusy() && keepName.isNotBlank(),modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),shape=RoundedCornerShape(14.dp)) {
                                if(keeping) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp) else Text("Keep this key in the app",fontWeight=FontWeight.Bold) }
                        }
                    }
                }
                if(cards.isNotEmpty() && !anyBusy()) {
                    SolidButton("Scan another key",TwistIcon.SCAN,modifier=Modifier.fillMaxWidth()) {
                        runCatching { walletExternalLaunch { scanner.launch(PrivateKeyCaptureActivity.options("Scan a $coinName private key")) } }
                            .onFailure { message="Camera unavailable. Tap Enter another key to type it instead." }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        NavButton("Check again",TwistIcon.REFRESH,modifier=Modifier.weight(1f),arrow=false) { key?.let { lookup(it) } }
                        NavButton("Enter another key",TwistIcon.KEY,modifier=Modifier.weight(1f),arrow=false) { key?.close(); key=null; cards.clear(); kept=false; message=null }
                    }
                }
                message?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick=onClose,enabled=!anyBusy(),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(14.dp)) {
                    Text(if(cards.values.any { it.result!=null }) "Done" else "Close",fontWeight=FontWeight.Bold) }
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

@Composable private fun SweepChainCard(chain: Chain, card: SweepCard, fiat: (Chain,Long)->String?, onSweep: ()->Unit) {
    Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                CoinIcon(chain,28.dp); Spacer(Modifier.width(10.dp))
                Text(chain.title,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                card.found?.let { Text("${formatTwistShort(it.confirmed)} ${chain.symbol}",fontWeight=FontWeight.Bold) }
            }
            val found=card.found
            val result=card.result
            when {
                result!=null -> {
                    Text(when { result.confirmed -> "Swept. It shows in your ${chain.title} wallet as not confirmed yet until it is in a block."
                        result.rejected -> "Not sent: the server refused it. The coins are still on the key."
                        else -> "Outcome not yet confirmed. Do not sweep again; check your ${chain.title} page in a few minutes." },
                        fontWeight=FontWeight.SemiBold,color=if(result.confirmed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Text(result.txid,fontFamily=FontFamily.Monospace,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                found==null -> card.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                else -> {
                    if(found.unconfirmed>0) Text("+${formatTwistShort(found.unconfirmed)} ${chain.symbol} still waiting for confirmation (can be swept once confirmed).",
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    val plan=card.plan
                    if(found.coins.isEmpty()) Text(if(found.unconfirmed>0) "Nothing confirmed to sweep yet." else "Nothing on this key.",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    else if(plan!=null) {
                        Text("You receive ${formatTwistShort(plan.amount)} ${chain.symbol}"+(fiat(chain,plan.amount)?.let { " ($it)" } ?: ""),fontWeight=FontWeight.SemiBold)
                        Text("Network fee ${formatTwistShort(plan.fee)} ${chain.symbol} · ${plan.rate} ${chain.feeUnit}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("To your ${chain.title} wallet: ${shortAddress(plan.destination.text.substringAfter(':'))}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        val left=found.confirmed-plan.coins.sumOf { it.output.claim.value }
                        if(left>0) Text("${formatTwistShort(left)} ${chain.symbol} stays on the key this time (too many small payments for one sweep, or not yet spendable). Keep the key and sweep again afterwards.",
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
                        Button(onClick=onSweep,enabled=!card.busy,modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),shape=RoundedCornerShape(14.dp)) {
                            if(card.busy) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp) else Text("Sweep into my wallet",fontWeight=FontWeight.Bold) }
                    }
                    card.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}
