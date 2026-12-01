package org.twistcoin.wallet

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Turns scanned QR text into an address for this chain (plain address, bitcoin: / bitcoincash: payment links). */
internal fun scannedChainAddress(chain: Chain, contents: String): String? =
    runCatching { ChainAddress.parse(chain,contents.trim().substringBefore('?')).text }.getOrNull()

/**
 * Converts an amount typed in money (e.g. "0.50" for 50p) into satoshis at the given price per coin, rounded down so
 * the payment is never more than the user typed. The review always shows the exact coin amount that will be sent.
 */
internal fun fiatToSats(text: String, perCoin: Double): Long {
    val input=text.trim().replace(',','.')
    require(input.matches(Regex("[0-9]{1,9}(\\.[0-9]{1,2})?"))) { "Enter an amount with at most two decimal places." }
    require(perCoin>0 && perCoin.isFinite())
    val sats=try { java.math.BigDecimal(input).movePointRight(8).divide(java.math.BigDecimal.valueOf(perCoin),0,java.math.RoundingMode.DOWN).longValueExact() }
        catch(e: ArithmeticException) { throw IllegalArgumentException("Amount too large.") }
    require(sats in 1..MAX_WISPS) { "Amount too small." }
    return sats
}
/** Money text (two decimals, rounded down) for an amount in satoshis, used when switching the amount field to money. */
internal fun satsToFiatText(sats: Long, perCoin: Double): String =
    java.math.BigDecimal.valueOf(perCoin).multiply(java.math.BigDecimal.valueOf(sats,8)).setScale(2,java.math.RoundingMode.DOWN).toPlainString()
internal fun satsToCoinText(sats: Long): String = java.math.BigDecimal.valueOf(sats,8).stripTrailingZeros().toPlainString()

/** A scanned Bitcoin / Bitcoin Cash payment: which coin, the address, and the amount if the link asks for one. */
internal data class ChainPaymentLink(val chain: Chain, val address: String, val amount: String?)

/** Reads "bitcoin:bc1…?amount=0.001", "bitcoincash:q…?amount=…" or a plain address. Returns null for anything else. */
internal fun parsePaymentLink(contents: String): ChainPaymentLink? {
    val text=contents.trim()
    if(text.length>2000) return null
    val chain=ChainAddress.guess(text) ?: return null
    val address=scannedChainAddress(chain,text) ?: return null
    val query=text.substringAfter('?',"")
    val amount=query.split('&').firstOrNull { it.lowercase().startsWith("amount=") }?.substringAfter('=')
        ?.takeIf { runCatching { parseSendAmount(it) }.isSuccess }
    return ChainPaymentLink(chain,address,amount)
}

/**
 * Full-screen Send for Bitcoin / Bitcoin Cash. Prepare review uses public data only; the phone unlock is asked once,
 * at Unlock and send. Nothing is retried automatically.
 */
@Composable internal fun ChainSendScreen(chain: Chain, prices: Prices?, initialRecipient: String? = null, initialAmount: String? = null,
    importedKey: ChainKeyEntry? = null, importedBalance: Long? = null, onClose: ()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val clipboard=LocalClipboardManager.current
    var recipient by remember { mutableStateOf(initialRecipient ?: "") }
    var amount by remember { mutableStateOf(initialAmount ?: "") }
    var sendAll by remember { mutableStateOf(false) }
    // Money entry only with a price from the last hour, so £ amounts are never converted at an old price.
    val perCoin=prices?.takeIf { System.currentTimeMillis()-it.at in 0..3_600_000L }?.perCoin?.get(chain)?.takeIf { it>0 && it.isFinite() }
    // true = the amount field is in money (e.g. £); the review still shows and sends an exact coin amount.
    var fiatMode by remember { mutableStateOf(false) }
    val money=prices?.let { PriceService.symbol(it.currency) } ?: "£"
    fun typedSats(): Long? = runCatching { if(fiatMode) fiatToSats(amount,perCoin!!) else parseSendAmount(amount) }.getOrNull()
    LaunchedEffect(perCoin) { if(perCoin==null && fiatMode) { fiatMode=false; amount="" } }
    var feeChoice by remember { mutableStateOf(0) }
    var customRate by remember { mutableStateOf("") }
    var rates by remember { mutableStateOf<Pair<Long,Long>?>(null) }
    var review by remember { mutableStateOf<ChainReview?>(null) }
    // A payment from an imported key (when importedKey is set) instead of from the recovery-word wallet.
    var importedReview by remember { mutableStateOf<ImportedChainPlan?>(null) }
    var result by remember { mutableStateOf<ChainSendResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val snapshot=remember { ChainCache.read(context,chain) }
    var ratesFailed by remember { mutableStateOf(false) }
    LaunchedEffect(chain) { rates=runCatching { withContext(Dispatchers.IO) { ChainNetwork.read(chain) { ChainSpend.feeRates(chain,it) } } }.getOrNull() ?: (if(chain==Chain.BCH) 1L to 2L else null)
        ratesFailed=rates==null }
    val scanner=rememberLauncherForActivityResult(WalletScanContract()) { r ->
        val text=r.contents
        if(text==null) message="Scan cancelled or camera unavailable. You can paste an address."
        else scannedChainAddress(chain,text)?.let { recipient=it; review=null; importedReview=null; message=null
            parsePaymentLink(text)?.amount?.let { requested -> amount=requested; sendAll=false; fiatMode=false } } ?: run { message="This QR code is not a ${chain.title} address." }
    }
    fun rate(): Long? = when(feeChoice) { 0 -> rates?.first; 1 -> rates?.second; else -> customRate.toLongOrNull()?.takeIf { it in 1..1000 } }
    fun fiat(sats: Long): String? = PriceService.value(prices,chain,sats)?.let { PriceService.format(prices!!.currency,it) }

    fun prepare() {
        val parsed=runCatching { ChainAddress.parse(chain,recipient) }
        val destination=parsed.getOrNull() ?: run { message=parsed.exceptionOrNull()?.message?.takeIf { it.contains("Bitcoin") } ?: "Enter a valid ${chain.title} address."; return }
        val sats: Long?=if(sendAll) null else typedSats() ?: run { message=if(fiatMode) "Enter an amount in $money with at most two decimal places." else "Enter an amount with at most eight decimal places."; return }
        val feeRate=rate() ?: run { message=if(feeChoice<2 && ratesFailed) "Could not load fee suggestions. Choose Custom and enter a rate, or try again later." else "Choose a network fee."; return }
        busy=true; message=null
        scope.launch {
            try {
                if(importedKey!=null) importedReview=withContext(Dispatchers.IO) { ImportedChainSpend.prepare(chain,importedKey,destination,sats,feeRate,SystemClock.elapsedRealtime()) }
                else review=withContext(Dispatchers.IO) { ChainSpend.prepare(context,chain,destination,sats,feeRate,SystemClock.elapsedRealtime()) }
            }
            catch(c: CancellationException) { throw c }
            catch(error: Exception) { message=when {
                error.message?.contains("Insufficient")==true -> "Not enough confirmed ${chain.title} for this amount plus the network fee. Payments still on their way can't be spent until they confirm."
                error.message?.contains("dust")==true -> "That amount is too small to send on the ${chain.title} network."
                error.message==SpendPlanner.TOO_MANY_INPUTS || error.message?.contains("Too many small payments")==true ->
                    "This needs more coins than fit in one payment (about 600). Merge them first: use Send everything to your own ${chain.title} Receive address, then send again."
                error.message?.contains("server could be reached")==true -> "Could not reach a ${chain.title} server. Nothing was sent. Check your connection and try again."
                else -> "Could not prepare the payment. Nothing was sent. Check your connection and try again." } }
            finally { busy=false }
        }
    }
    fun send(resultCode: Int) {
        // A late or repeated unlock answer must never show "cancelled" over a payment that is sending or has been sent.
        if(sending || result!=null) return
        val reviewed=review; val importedPlan=importedReview
        if(reviewed==null && importedPlan==null) return
        if(resultCode!=Activity.RESULT_OK) { busy=false; message="Phone unlock cancelled. Nothing was sent."; return }
        sending=true; message=null
        scope.launch {
            try {
                val outcome=withContext(Dispatchers.IO) {
                    if(importedPlan!=null) ChainKeyVault(context).unlock(importedPlan.entry).use { key ->
                        ImportedChainSpend.signAndSend(context,importedPlan,key,SystemClock.elapsedRealtime()) }
                    else WalletVault(context).unlockWallet().use { unlocked ->
                        ChainSpend.signAndSend(context,reviewed!!,WalletEntropy.recoveryWords(unlocked.entropy),SystemClock.elapsedRealtime())
                    }
                }
                result=outcome; review=null; importedReview=null; message=null
                if(outcome.confirmed) PaymentNotifications.post(context,outcome.txid,"${chain.title} sent")
                runCatching { withContext(Dispatchers.IO) { ChainScanner.load(context,chain) } }
            } catch(c: CancellationException) { throw c }
            catch(error: Exception) { review=null; importedReview=null; message="Nothing was sent. "+when {
                error.message?.contains("expired")==true -> "The review expired after 2 minutes. Prepare it again."
                error.message?.contains("no longer available")==true || error.message?.contains("Chain changed")==true -> "Your coins changed since the review. Prepare it again."
                error.message==ChainKeyVault.LOCK_CHANGED -> ChainKeyVault.LOCK_CHANGED
                error.message?.contains("server could be reached")==true -> "Could not reach a ${chain.title} server. Check your connection, then prepare the payment again."
                else -> "Prepare the payment again and retry." } }
            finally { busy=false; sending=false }
        }
    }
    val unlock=rememberLauncherForActivityResult(WalletCredentialContract()) { r -> send(r.resultCode) }
    fun requestUnlock() {
        val keyguard=context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        @Suppress("DEPRECATION")
        val intent=keyguard.createConfirmDeviceCredentialIntent("Unlock Braid Wallet","Confirm the reviewed ${chain.title} payment") ?: run { message="Set a phone screen lock first."; return }
        busy=true; message=null
        try { walletExternalLaunch { unlock.launch(intent) } } catch(error: Exception) { busy=false; message="Phone unlock could not open." }
    }

    BackHandler { if(!busy) onClose() }
    Box(Modifier.fillMaxSize()) { Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
        Column(Modifier.testTag("chain-send").windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick=onClose,enabled=!busy,modifier=Modifier.semantics { contentDescription="Back" }) { TwistIconView(TwistIcon.BACK,MaterialTheme.colorScheme.onSurface) }
                CoinIcon(chain,28.dp); Spacer(Modifier.width(10.dp))
                Text(if(result!=null) "Sent" else if(review!=null || importedReview!=null) "Review ${chain.symbol} payment" else if(importedKey!=null) "Send from ${importedKey.name}" else "Send ${chain.title}",maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                val done=result
                val r=review?.let { ReviewView(it.plan.amount,it.plan.fee,it.plan.change,it.recipient.text,it.rate,ChainSpend.feeLooksHigh(it),"back to your wallet") }
                    ?: importedReview?.let { ReviewView(it.amount,it.fee,it.change,it.recipient.text,it.rate,it.rate>ChainSpend.HIGH_RATE || it.fee*20>it.amount,"back to ${it.entry.name}") }
                if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if(done!=null) {
                    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Surface(color=if(done.confirmed) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,shape=CircleShape,modifier=Modifier.size(72.dp)) {
                            Box(contentAlignment=Alignment.Center) { Text(if(done.confirmed) "✓" else if(done.rejected) "✕" else "?",fontSize=34.sp,fontWeight=FontWeight.Bold) } }
                        Text(if(done.confirmed) "Payment sent" else if(done.rejected) "Not sent" else "Outcome not yet confirmed",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                        Text(when {
                            done.confirmed -> "The network accepted it. It appears as \"Not confirmed yet\" until it is in a block."
                            done.rejected -> "The server refused this payment and it is not on the network. Your coins have not moved. Update the ${chain.title} page, then try again."
                            else -> "Do not send it again. Refresh the ${chain.title} page in a few minutes to see whether it went through."
                        },textAlign=TextAlign.Center,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(done.txid,fontFamily=FontFamily.Monospace,fontSize=12.sp,textAlign=TextAlign.Center)
                        var copied by remember { mutableStateOf(false) }
                        NavButton(if(copied) "Transaction ID copied" else "Copy transaction ID",TwistIcon.COPY,modifier=Modifier.fillMaxWidth(),arrow=false) { clipboard.setText(AnnotatedString(done.txid)); copied=true }
                    }
                } else if(r!=null) {
                    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
                        Text("You are sending",color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${formatTwistShort(r.amount)} ${chain.symbol}",fontSize=32.sp,fontWeight=FontWeight.ExtraBold)
                        fiat(r.amount)?.let { Text(it,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                        if(fiatMode && perCoin!=null) Text("Converted at ${PriceService.format(prices!!.currency,perCoin)} per ${chain.symbol}. The ${chain.symbol} amount above is what is sent.",
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center)
                    }
                    Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            Text("From",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(importedKey?.let { "${it.name} (imported key)" } ?: "Your ${chain.title} wallet",fontWeight=FontWeight.SemiBold)
                            Text("To",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            recipientName(context,r.recipient)?.let { Text(it,fontWeight=FontWeight.SemiBold) }
                            Text(r.recipient,fontFamily=FontFamily.Monospace,fontSize=13.sp)
                            Text("Network fee: ${formatTwistShort(r.fee)} ${chain.symbol}"+(fiat(r.fee)?.let { " ($it)" } ?: "")+" · ${r.rate} ${chain.feeUnit}")
                            if(r.change>0) Text("Change: ${formatTwistShort(r.change)} ${chain.symbol} ${r.changeTo}",color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Total: ${formatTwistShort(Math.addExact(r.amount,r.fee))} ${chain.symbol}"+(fiat(r.amount+r.fee)?.let { " ($it)" } ?: ""),fontWeight=FontWeight.Bold)
                        }
                    }
                    if(r.highFee) Surface(color=MaterialTheme.colorScheme.errorContainer,shape=RoundedCornerShape(14.dp),modifier=Modifier.fillMaxWidth()) {
                        Text("High fee: the network fee is ${if(r.rate>ChainSpend.HIGH_RATE) "over ${ChainSpend.HIGH_RATE} ${chain.feeUnit}" else "more than 5% of the amount"}. Check this is what you want, or go back and pick a lower fee.",
                            modifier=Modifier.padding(12.dp),color=MaterialTheme.colorScheme.onErrorContainer,fontWeight=FontWeight.SemiBold)
                    }
                    Text("Check the address carefully. A sent payment cannot be reversed. This review expires after 2 minutes.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(importedKey?.let { "From ${it.name} (imported key)" } ?: "${chain.title} wallet",fontWeight=FontWeight.Bold)
                            Text((if(importedKey!=null) importedBalance else snapshot?.shown)?.let { "Spendable ${formatTwistShort(it)} ${chain.symbol}"+(fiat(it)?.let { f -> " · $f" } ?: "") } ?: "Balance shown after the next update",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    OutlinedTextField(recipient,{ recipient=it; review=null; importedReview=null },label={ Text("${chain.title} address") },enabled=!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        SolidButton("Paste",TwistIcon.COPY,enabled=!busy,modifier=Modifier.weight(1f)) { clipboard.getText()?.text?.trim()?.let { recipient=it } }
                        SolidButton("Scan QR",TwistIcon.SCAN,enabled=!busy,modifier=Modifier.weight(1f)) {
                            runCatching { walletExternalLaunch { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan a ${chain.title} address").setBarcodeImageEnabled(false).setBeepEnabled(false)) } }
                                .onFailure { message="Camera unavailable. You can paste the address." } }
                    }
                    if(sendAll) Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                            Text("Send everything",fontWeight=FontWeight.Bold)
                            Text((if(importedKey!=null) "All confirmed ${chain.title} on ${importedKey.name}" else "All confirmed ${chain.title}")+((if(importedKey!=null) importedBalance else snapshot?.shown)?.let { " (about ${formatTwistShort(it)} ${chain.symbol})" } ?: "")+". The network fee is taken from it. Tiny amounts worth less than their own fee are left behind.",
                                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else Row(verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(amount,{ amount=it; review=null; importedReview=null },label={ Text(if(fiatMode) "Amount in $money" else "Amount in ${chain.symbol}") },
                            prefix=if(fiatMode) ({ Text(money) }) else null,enabled=!busy,singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(16.dp),
                            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
                            supportingText={ typedSats()?.let { sats ->
                                // Say straight away when the amount is more than this wallet (or key) can spend, rather than at the review.
                                val have=if(importedKey!=null) importedBalance else snapshot?.shown
                                val tooMuch=have!=null && !sendAll && sats>have
                                Text((if(fiatMode) "≈ ${satsToCoinText(sats)} ${chain.symbol}" else fiat(sats)?.let { "≈ $it" } ?: "")+
                                    (if(tooMuch) (if(fiatMode || fiat(sats)!=null) " · " else "")+"More than you have (${formatTwistShort(have!!)} ${chain.symbol})" else ""),
                                    color=if(tooMuch) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified,
                                    fontWeight=if(tooMuch) FontWeight.Bold else null) } },
                            isError=typedSats()?.let { sats -> val have=if(importedKey!=null) importedBalance else snapshot?.shown; have!=null && !sendAll && sats>have } ?: false)
                        // Switch between typing coins and typing money; the current value is converted, not lost.
                        if(perCoin!=null) OutlinedButton(onClick={
                            val sats=typedSats()
                            fiatMode=!fiatMode
                            amount=sats?.let { if(fiatMode) satsToFiatText(it,perCoin) else satsToCoinText(it) } ?: ""
                            review=null; importedReview=null; message=null
                        },enabled=!busy,shape=RoundedCornerShape(14.dp),modifier=Modifier.padding(top=8.dp).heightIn(min=52.dp).semantics { contentDescription=if(fiatMode) "Enter amount in ${chain.symbol}" else "Enter amount in $money" }) {
                            Text(if(fiatMode) chain.symbol else money,fontWeight=FontWeight.ExtraBold,fontSize=16.sp) }
                    }
                    TextButton(onClick={ sendAll=!sendAll; review=null; importedReview=null; message=null },enabled=!busy) { Text(if(sendAll) "Enter an amount instead" else "Send everything",fontWeight=FontWeight.Bold) }
                    Text("Network fee",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        listOf("Standard" to rates?.first,"Priority" to rates?.second,"Custom" to null).forEachIndexed { index,(label,value) ->
                            val on=feeChoice==index
                            Surface(onClick={ feeChoice=index },shape=RoundedCornerShape(14.dp),color=if(on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                border=BorderStroke(if(on) 2.dp else 1.dp,if(on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),modifier=Modifier.weight(1f)) {
                                Column(Modifier.padding(vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                    Text(label,fontWeight=FontWeight.Bold)
                                    Text(if(index==2) (customRate.takeIf { it.isNotBlank() }?.let { "$it ${chain.feeUnit}" } ?: "Set rate") else value?.let { "$it ${chain.feeUnit}" } ?: if(ratesFailed) "Unavailable" else "…",style=MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if(feeChoice==2) OutlinedTextField(customRate,{ customRate=it.filter { c -> c.isDigit() }.take(4) },label={ Text("Fee rate (${chain.feeUnit})") },singleLine=true,modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                    Text("The exact fee is shown on the review before anything is sent.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                message?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            }
            when {
                result!=null -> Button(onClick=onClose,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),shape=RoundedCornerShape(16.dp)) { Text("Done",fontWeight=FontWeight.Bold) }
                review!=null || importedReview!=null -> {
                    Button(onClick={ requestUnlock() },enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),shape=RoundedCornerShape(16.dp)) { Text("Unlock and send",fontWeight=FontWeight.Bold) }
                    NavButton("Edit payment",TwistIcon.EDIT,enabled=!busy,modifier=Modifier.fillMaxWidth(),arrow=false) { review=null; importedReview=null }
                }
                else -> Button(onClick={ prepare() },enabled=!busy && recipient.isNotBlank() && (sendAll || amount.isNotBlank()),modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),shape=RoundedCornerShape(16.dp)) { Text("Prepare review",fontWeight=FontWeight.Bold) }
            }
            if(result==null) OutlinedButton(onClick=onClose,enabled=!busy,shape=RoundedCornerShape(14.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("Close",fontWeight=FontWeight.Bold) }
        }
    } }
}

/** What the review card shows, for a payment from the wallet or from an imported key. */
private data class ReviewView(val amount: Long, val fee: Long, val change: Long, val recipient: String, val rate: Long, val highFee: Boolean, val changeTo: String)
