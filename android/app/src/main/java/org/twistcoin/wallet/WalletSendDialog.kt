package org.twistcoin.wallet

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.*
import kotlinx.coroutines.*

@Composable
internal fun WalletSendDialog(onClose: ()->Unit, broadcastEnabled: Boolean = false, initialReview: PreparedSend? = null, imported: ImportedKeyEntry? = null, initialRecipient: String? = null, consolidate: Boolean = false) {
    val context=LocalContext.current
    val vault=remember { WalletVault(context) }
    val scope=rememberCoroutineScope()
    var recipient by remember { mutableStateOf(initialRecipient ?: "") }
    val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
    var customFee by remember { mutableStateOf(false) }
    var sendResult by remember { mutableStateOf<SendResult?>(null) }
    var unlockInFlight by remember { mutableStateOf(false) }
    var consolidateMode by remember { mutableStateOf(consolidate) }
    var amount by remember { mutableStateOf("") }
    // Max: send everything that fits in one payment, fee taken from it. Typing an amount turns it off.
    var sendMax by remember { mutableStateOf(false) }
    // The amount Max will send, worked out from the coins (null while working it out or if it could not be found).
    var maxWisps by remember { mutableStateOf<Long?>(null) }
    var maxChecking by remember { mutableStateOf(false) }
    var rate by remember { mutableStateOf("1") }
    var account by remember { mutableStateOf<PublicWalletAccount?>(null) }
    var prepared by remember { mutableStateOf(initialReview) }
    var busy by remember { mutableStateOf(false) }
    var syncHeight by remember { mutableStateOf<Int?>(null) }
    val syncProgress: (Int)->Unit = { height -> scope.launch { syncHeight=height } }
    var sending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val recipientScanner=rememberLauncherForActivityResult(WalletScanContract()) { result ->
        if(result.contents==null) message="Scan cancelled or camera unavailable. You can paste an address."
        else { val address=scannedAddress(result.contents!!); if(address==null) message="This QR code is not a public TwistCoin address." else { recipient=address; prepared=null; message=null } }
    }
    val recipientScriptBytes=runCatching { TwistAddress.parse(recipient.trim()).script.size }.getOrDefault(22)
    LaunchedEffect(sendMax,rate,recipientScriptBytes) {
        if(!sendMax) { maxWisps=null; return@LaunchedEffect }
        val feeRate=rate.toLongOrNull()?.takeIf { it in 1..10_000 } ?: return@LaunchedEffect
        maxChecking=true; maxWisps=null
        try {
            maxWisps=withContext(Dispatchers.IO) { runCatching {
                if(imported!=null) WalletNetwork.useImported(context,TwistAddress.parse(imported.address),syncProgress) { c -> ImportedSendCoordinator(context,c::call).maxAmount(imported,recipientScriptBytes,feeRate) }
                else { val acct=PublicAccountStore(context).read() ?: error("no public account")
                    WalletNetwork.use(context,acct,progress=syncProgress) { c -> WalletSendCoordinator(context,c::call).maxAmount(acct,recipientScriptBytes,feeRate) } }
            }.getOrNull() }
            if(maxWisps==null && sendMax) message="Couldn't work out the maximum just now. Tap Prepare review: the review shows the exact amount."
        } finally { maxChecking=false }
    }
    var trail by remember { mutableStateOf(SendTrail.read(context)) }
    LaunchedEffect(busy,prepared,sendResult,message,syncHeight) { trail=SendTrail.read(context) }
    DisposableEffect(Unit) { SendTrail.add(context,"Send screen opened"+(if(consolidateMode) " (consolidate)" else "")); onDispose { SendTrail.add(context,"Send screen closed"); account=null; prepared=null } }
    fun onUnlocked(resultCode: Int) {
        SendTrail.add(context,"Unlock result "+(if(resultCode==Activity.RESULT_OK) "OK" else "not OK ($resultCode)")+"; send=$sending; review=${prepared!=null}; account=${account!=null}")
        // A late or repeated unlock answer must never show "cancelled" over (or start a second copy of) a payment in progress or sent.
        if(unlockInFlight || sendResult!=null) return
        if(resultCode != Activity.RESULT_OK) { busy=false; message="Device unlock cancelled. Nothing was sent." }
        else {
            val sendRequested=sending
            val reviewed=prepared
            unlockInFlight=true; message=null
            scope.launch {
                var attemptedId: String? = null
                try {
                    
                    if(imported!=null) {
                        val outcome=withContext(Dispatchers.IO) {
                            WalletNetwork.useImported(context,TwistAddress.parse(imported.address),syncProgress) { connection ->
                                val coordinator=ImportedSendCoordinator(context,connection::call)
                                if(sendRequested) {
                                    require(broadcastEnabled)
                                    val review=reviewed ?: error("Review expired")
                                    val previous=coordinator.revalidate(review,imported)
                                    val signed=ImportedKeyVault(context).unlock(imported.address).use { key -> coordinator.sign(review,imported,previous,key,SystemClock.elapsedRealtime()) }
                                    val id=org.bitcoinj.core.Transaction(org.bitcoinj.params.MainNetParams.get(),signed).txId.toString()
                                    attemptedId=id
                                    TransactionBroadcaster(BroadcastJournal(context),connection::call).submit(signed,id)
                                    null to id
                                } else coordinator.prepare(imported,TwistAddress.parse(recipient),if(sendMax) null else parseSendAmount(amount),rate.toLong(),SystemClock.elapsedRealtime()) to null
                            }
                        }
                        prepared=outcome.first
                        outcome.second?.let { id -> reviewed?.let { r -> recordLocalTwist(context,id,r) }; PaymentNotifications.post(context,id,"TWIST sent"); reviewed?.let { r -> sendResult=SendResult(id,true,r.recipient.text,r.plan.amount,r.plan.fee,sourceLabel(context,r,imported)) } }
                    } else if(sendRequested) {
                        require(broadcastEnabled)
                        val review=reviewed ?: error("Review expired")
                        val publicAccount=account ?: error("Wallet expired")
                        SendTrail.add(context,"Connecting to network")
                        val id=withContext(Dispatchers.IO) {
                            WalletNetwork.use(context,publicAccount,progress=syncProgress) { connection ->
                                SendTrail.add(context,"Connected; re-checking coins")
                                val coordinator=WalletSendCoordinator(context,connection::call)
                                val previous=coordinator.revalidate(review,publicAccount)
                                SendTrail.add(context,"Coins re-checked; signing")
                                val signed=vault.unlockWallet().use { unlocked ->
                                    coordinator.signAfterUnlock(review,previous,WalletEntropy.recoveryWords(unlocked.entropy),unlocked.descriptor,SystemClock.elapsedRealtime(),true)
                                }
                                val txid=org.bitcoinj.core.Transaction(org.bitcoinj.params.MainNetParams.get(),signed).txId.toString()
                                attemptedId=txid
                                SendTrail.add(context,"Signed ${txid.take(8)}; broadcasting")
                                TransactionBroadcaster(BroadcastJournal(context),connection::call).submit(signed,txid,singleAttempt=!broadcastEnabled).also { SendTrail.add(context,"Broadcast confirmed by node") }
                            }
                        }
                        prepared=null
                        recordLocalTwist(context,id,review)
                        PaymentNotifications.post(context,id,"TWIST sent")
                        sendResult=SendResult(id,true,review.recipient.text,review.plan.amount,review.plan.fee,sourceLabel(context,review,imported))
                    } else {
                        val feeRate=rate.toLong()
                        val destination=if(consolidateMode) null else TwistAddress.parse(recipient)
                        val wisps: Long?=if(consolidateMode) 0L else if(sendMax) null else parseSendAmount(amount)
                        val outcome=withContext(Dispatchers.IO) {
                            val publicAccount=PublicAccountStore(context).read()
                                ?: vault.unlockWallet().use { unlocked -> WalletDerivation.publicAccount(WalletEntropy.recoveryWords(unlocked.entropy),unlocked.descriptor.coinType).also { PublicAccountStore(context).save(it) } }
                            val review=WalletNetwork.use(context,publicAccount,progress=syncProgress) { connection ->
                                val coordinator=WalletSendCoordinator(context,connection::call)
                                if(consolidateMode) coordinator.prepareConsolidation(publicAccount,feeRate,SystemClock.elapsedRealtime())
                                else coordinator.prepare(publicAccount,destination!!,wisps,feeRate,SystemClock.elapsedRealtime())
                            }
                            publicAccount to review
                        }
                        account=outcome.first; prepared=outcome.second; message=null
                    }
                } catch(cancelled: CancellationException) {
                    // Only a real coroutine cancellation (screen closed) may end silently; any other
                    // CancellationException from a library is an ordinary failure and must reach the screen.
                    if(!currentCoroutineContext().isActive) { SendTrail.add(context,"Interrupted (screen closed)"); throw cancelled }
                    SendTrail.add(context,"Failed: "+safeErrorDetail(cancelled))
                    val unknown=sendRequested && attemptedId!=null && runCatching { BroadcastJournal(context).read().containsKey(attemptedId) }.getOrDefault(true)
                    if(unknown) reviewed?.let { r -> recordLocalTwist(context,attemptedId!!,r,unknown=true); sendResult=SendResult(attemptedId!!,false,r.recipient.text,r.plan.amount,r.plan.fee,sourceLabel(context,r,imported)) }
                    prepared=null
                    message=if(unknown) "Send outcome unknown. Do not repeat this payment. Transaction: $attemptedId" else sendPreparationMessage(cancelled)
                } catch(error: Throwable) {
                    SendTrail.add(context,"Failed: "+(if(error is Exception) safeErrorDetail(error) else error.javaClass.simpleName))
                    prepared=null
                    val unknown=sendRequested && attemptedId!=null && runCatching { BroadcastJournal(context).read().containsKey(attemptedId) }.getOrDefault(true)
                    if(unknown) reviewed?.let { r -> recordLocalTwist(context,attemptedId!!,r,unknown=true); sendResult=SendResult(attemptedId!!,false,r.recipient.text,r.plan.amount,r.plan.fee,sourceLabel(context,r,imported)) }
                    message=if(unknown) "Send outcome unknown. Do not repeat this payment. Refresh wallet totals or the imported balance to check it. Transaction: $attemptedId"
                        else if(sendRequested) "Nothing was sent. "+when {
                            error.message?.startsWith("Chain changed") == true -> "The network changed while checking. Tap Prepare review and send again."
                            error.message?.contains("expired") == true -> "The review expired after 2 minutes. Tap Prepare review and send again."
                            else -> "Prepare a new review and try again. Details: "+safeErrorDetail(error)
                        }
                        else if(error is Exception) sendPreparationMessage(error) else "Nothing was sent. The phone could not finish preparing this. Details: "+error.javaClass.simpleName
                } finally { busy=false; unlockInFlight=false }
            }
        }
    }
    val unlock=rememberLauncherForActivityResult(WalletCredentialContract()) { result -> onUnlocked(result.resultCode) }
    fun requestUnlock(send: Boolean) {
        if(!send) {
            try { if(!consolidateMode) { TwistAddress.parse(recipient); if(!sendMax) parseSendAmount(amount) }; require(rate.toLong() in 1..10_000) }
            catch(error: Exception) { message="Check the recipient address, amount and fee rate before continuing."; return }
        }
        val keyguard=context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if(!keyguard.isDeviceSecure) { message="Set a device screen lock first."; return }
        // Preparing a review uses public data only; the phone unlock is asked once, at Unlock and send.
        if(!send && (imported!=null || PublicAccountStore(context).read()!=null)) {
            SendTrail.add(context,"Prepare review tapped (no unlock needed)")
            sending=false; syncHeight=null; busy=true
            onUnlocked(Activity.RESULT_OK)
            return
        }
        @Suppress("DEPRECATION")
        val intent=keyguard.createConfirmDeviceCredentialIntent("Unlock Braid Wallet",if(send) "Confirm the reviewed Send" else "Prepare a Send")
        if(intent==null) { message="Device unlock unavailable."; return }
        SendTrail.add(context,if(send) "Unlock and send tapped" else "Prepare review tapped")
        sending=send; syncHeight=null; busy=true
        try { unlock.launch(intent) } catch(error: Exception) { WalletExternalScreen.finish(); busy=false; message="Device unlock unavailable." }
    }
    // Drawn as a full-screen layer inside the main screen (not a separate dialog window), so Android's
    // status bar, navigation bar and keyboard sizes are known and the content stays clear of them.
    androidx.activity.compose.BackHandler { if(!busy) onClose() }
    Box(Modifier.fillMaxSize()) {
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick=onClose,enabled=!busy,modifier=Modifier.semantics { contentDescription="Back" }) { TwistIconView(TwistIcon.BACK,MaterialTheme.colorScheme.onSurface) }
                    Text(if(sendResult!=null) (if(sendResult!!.confirmed) "Sent" else "Send status") else if(prepared==null) (if(consolidateMode) "Merge small payments" else "Send TWIST") else "Review Send",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    if(!broadcastEnabled) Text("Send is not enabled in this test build. Backup and restore have been checked on the phone. A separate disposable transaction must still be verified on the public network before Send is enabled.")
                    if(busy) Surface(color=MaterialTheme.colorScheme.primaryContainer,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth().testTag("send-progress")) {
                        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text(if(sending) "Sending… keep this screen open" else "Preparing review…",fontWeight=FontWeight.ExtraBold,fontSize=18.sp)
                            Text(if(sending) "Checking your coins against the network, then signing and sending. This can take a few minutes. Do not tap anything." else "Checking the network for your spendable coins. This can take a few minutes the first time.",style=MaterialTheme.typography.bodyMedium)
                            syncHeight?.let { Text("Checking public blocks · $it",style=MaterialTheme.typography.bodySmall) }
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    val review=prepared
                    val done=sendResult
                    if(done!=null) SendResultView(done)
                    else if(review==null && consolidateMode) {
                        Text("Merges up to 100 small mature payments (under 100 TWIST each, such as mining rewards) into one. The coins stay in your TwistCoin wallet; only the network fee is spent. Repeat to merge more.",color=MaterialTheme.colorScheme.onSurfaceVariant)
                        SendLabel("Network fee")
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            FeeChoice("Standard","1 wisp/vB",!customFee && rate=="1",Modifier.weight(1f)) { customFee=false; rate="1" }
                            FeeChoice("Priority","5 wisp/vB",!customFee && rate=="5",Modifier.weight(1f)) { customFee=false; rate="5" }
                        }
                        Text("The exact fee is shown on the review screen before anything is sent.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if(review==null) {
                        SendLabel("From")
                        Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(horizontal=16.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                                val label=imported?.let { entry -> context.getSharedPreferences("owned-wallet-labels",Context.MODE_PRIVATE).getString(entry.address,null) ?: "Imported wallet" } ?: "TwistCoin wallet"
                                val available=imported?.let { LatestBalances.imported(it.address) } ?: LatestBalances.recoveryWallet()
                                Text(label,fontWeight=FontWeight.Bold,fontSize=15.sp)
                                Text(available?.let { "Balance ${formatTwistShort(it)} TWIST" } ?: "Balance shown after the next update",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                imported?.let { Text("Change returns to ${it.address}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                        SendLabel("To")
                        OutlinedTextField(recipient,{ recipient=it },label={ Text("Recipient TwistCoin address") },enabled=!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp))
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            SolidButton("Paste",TwistIcon.COPY,enabled=!busy,modifier=Modifier.weight(1f)) { clipboard.getText()?.text?.trim()?.let { recipient=it } }
                            SolidButton("Scan QR",TwistIcon.SCAN,enabled=!busy,modifier=Modifier.weight(1f)) { runCatching { walletExternalLaunch { recipientScanner.launch(com.journeyapps.barcodescanner.ScanOptions().setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE).setPrompt("Scan recipient TwistCoin address").setBarcodeImageEnabled(false).setBeepEnabled(false)) } }.onFailure { message="Camera unavailable. You can paste the recipient address." } }
                        }
                        SendLabel("Amount")
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(if(sendMax) (maxWisps?.let { formatTwistShort(it) } ?: if(maxChecking) "Working out…" else "Max") else amount,{ if(!sendMax) { amount=it; prepared=null } },label={ Text(if(sendMax) "Max: whole balance, less the fee (TWIST)" else "Amount in TWIST") },enabled=!busy,readOnly=sendMax,singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(16.dp),
                                textStyle=LocalTextStyle.current.copy(fontSize=22.sp,fontWeight=FontWeight.Bold),
                                keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Decimal))
                            FilterChip(selected=sendMax,enabled=!busy,label={ Text(if(sendMax) "Clear" else "Max",fontWeight=FontWeight.Bold) },onClick={
                                sendMax=!sendMax; prepared=null; message=null; maxWisps=null
                            })
                        }
                        // Say straight away when the amount is more than this wallet holds, rather than at the review.
                        val held=imported?.let { LatestBalances.imported(it.address) } ?: LatestBalances.recoveryWallet()
                        val typed=if(sendMax) null else runCatching { parseSendAmount(amount) }.getOrNull()
                        if(held!=null && typed!=null && typed>held) Text("More than you have (${formatTwistShort(held)} TWIST)",
                            color=MaterialTheme.colorScheme.error,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.bodySmall)
                        if(sendMax) Text("Sends your whole balance with the network fee taken from it, in one payment. The exact amount is shown on the review screen.",
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        SendLabel("Network fee")
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            FeeChoice("Standard","1 wisp/vB",!customFee && rate=="1",Modifier.weight(1f)) { customFee=false; rate="1" }
                            FeeChoice("Priority","5 wisp/vB",!customFee && rate=="5",Modifier.weight(1f)) { customFee=false; rate="5" }
                            FeeChoice("Custom",if(customFee) "$rate wisp/vB" else "Set rate",customFee,Modifier.weight(1f)) { customFee=true }
                        }
                        if(customFee) OutlinedTextField(rate,{ rate=it },label={ Text("Fee rate (wisps per virtual byte)") },enabled=!busy,singleLine=true,modifier=Modifier.fillMaxWidth())
                        Text("The exact fee is shown on the review screen before anything is sent.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Text(if(consolidateMode) "Merging into one payment" else "You are sending",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${formatTwistShort(review.plan.amount)} TWIST",fontSize=if(formatTwistShort(review.plan.amount).length>9) 24.sp else 36.sp,lineHeight=40.sp,fontWeight=FontWeight.ExtraBold,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(horizontal=16.dp,vertical=6.dp)) {
                                sourceLabel(context,review,imported).takeIf { it.isNotEmpty() }?.let { ReviewLine("From: $it") }
                                ReviewLine(if(consolidateMode) "To: your wallet (${review.recipient.text.takeLast(8)})" else "To: "+(recipientName(context,review.recipient.text)?.let { "$it\n" } ?: "")+review.recipient.text)
                                ReviewLine("Amount: ${formatTwist(review.plan.amount)} TWIST")
                                ReviewLine("Network fee: ${formatTwist(review.plan.fee)} TWIST")
                                if(review.plan.change>0) ReviewLine("Change: ${formatTwist(review.plan.change)} TWIST to your wallet")
                                ReviewLine("Total: ${formatTwist(Math.addExact(review.plan.amount,review.plan.fee))} TWIST",bold=true,last=true)
                            }
                        }
                        if(sendMax && review.plan.inputs.size>=SpendPlanner.maxInputs(69L)) Text("This is the most one payment can carry (about 600 coins). The rest stays in your wallet; send again with Max, or use Merge small payments first.",
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.SemiBold)
                        Text("Check the address carefully. A sent payment cannot be reversed.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // Problems (especially "Nothing was sent") in a clear box rather than plain text that is easy to miss.
                    message?.let { m -> Surface(color=MaterialTheme.colorScheme.errorContainer,shape=RoundedCornerShape(14.dp),modifier=Modifier.fillMaxWidth().testTag("send-message")) {
                        Text(m,Modifier.padding(14.dp),color=MaterialTheme.colorScheme.onErrorContainer,fontWeight=if(m.startsWith("Nothing was sent") || m.startsWith("Send outcome unknown")) FontWeight.Bold else FontWeight.Normal) } }
                    if(!consolidateMode && message==sendPreparationMessage(IllegalArgumentException(SpendPlanner.TOO_MANY_INPUTS)))
                        NavButton("Merge small payments first",TwistIcon.COINS,enabled=!busy,modifier=Modifier.fillMaxWidth()) { consolidateMode=true; prepared=null; message=null }
                    if(trail.isNotBlank()) {
                        var showTrail by remember { mutableStateOf(false) }
                        NavButton(if(showTrail) "Hide details" else "Details",TwistIcon.ACTIVITY,accent=MaterialTheme.colorScheme.onSurfaceVariant,arrow=false) { showTrail=!showTrail }
                        if(showTrail) Text("Recent steps\n"+trail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("send-trail"))
                    }

                }
                val review=prepared
                if(sendResult!=null) {
                    Button(onClick=onClose,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),shape=RoundedCornerShape(16.dp)) { Text("Done",fontWeight=FontWeight.Bold) }
                } else if(review==null) {
                    Button(onClick={ requestUnlock(false) },enabled=!busy && (consolidateMode || (recipient.isNotBlank() && (sendMax || amount.isNotBlank()))),modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),shape=RoundedCornerShape(16.dp)) { Text("Prepare review",fontWeight=FontWeight.Bold) }
                } else {
                    Button(onClick={ requestUnlock(true) },enabled=!busy && broadcastEnabled,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),shape=RoundedCornerShape(16.dp)) { Text("Unlock and send",fontWeight=FontWeight.Bold) }
                    NavButton("Edit Send",TwistIcon.EDIT,enabled=!busy,modifier=Modifier.fillMaxWidth(),arrow=false) { prepared=null; account=null }
                }
                if(sendResult==null) OutlinedButton(onClick=onClose,enabled=!busy,shape=RoundedCornerShape(14.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("Close",fontWeight=FontWeight.Bold) }
            }
        }
    }
}

/** What actually happened after Unlock and send. */
internal data class SendResult(val txid: String, val confirmed: Boolean, val recipient: String, val amount: Long, val fee: Long, val from: String)

/** "Address 3", "Address 1 and Change 2" or the imported wallet's name, from the reviewed inputs. */
internal fun sourceLabel(context: Context, review: PreparedSend, imported: ImportedKeyEntry?): String {
    if(imported!=null) return context.getSharedPreferences("owned-wallet-labels",Context.MODE_PRIVATE).getString(imported.address,null) ?: "Imported wallet"
    val counts=review.locations.values.groupingBy { it }.eachCount().toSortedMap(compareBy<KeyLocation> { it.branch }.thenBy { it.index })
    if(counts.isEmpty()) return ""
    val account=runCatching { PublicAccountStore(context).read() }.getOrNull()
    return counts.entries.joinToString(", ") { (location,n) ->
        val custom=account?.let { runCatching { OwnedLabels.read(context,it.address(location.branch,location.index).text) }.getOrNull() }
        val name=custom ?: if(location.branch==0) "Address ${location.index+1}" else "Change ${location.index+1}"
        if(n==1) name else "$name ($n payments)"
    }
}

/** Name of a recipient the person has saved on Watch, or named in My wallet. */
internal fun recipientName(context: Context, address: String): String? =
    runCatching { WatchList.decode(context.getSharedPreferences("watch-only",Context.MODE_PRIVATE).getString("watch-list",null)).firstOrNull { it.address==address }?.name }.getOrNull()
        ?: OwnedLabels.read(context,address)

@Composable private fun SendResultView(done: SendResult) {
    val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Surface(color=if(done.confirmed) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,shape=androidx.compose.foundation.shape.CircleShape,modifier=Modifier.size(72.dp)) {
            Box(contentAlignment=Alignment.Center) { Text(if(done.confirmed) "✓" else "?",fontSize=34.sp,fontWeight=FontWeight.Bold,color=if(done.confirmed) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onErrorContainer) }
        }
        Text(if(done.confirmed) "Sent" else "Outcome not yet confirmed",fontSize=24.sp,fontWeight=FontWeight.ExtraBold)
        Text("${formatTwistShort(done.amount)} TWIST",fontSize=32.sp,fontWeight=FontWeight.ExtraBold)
        if(!done.confirmed) Text("The payment may still go through. Do not send it again. Check the recipient on the Watch page or wait for it to appear in activity.",color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
    }
    Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal=16.dp,vertical=6.dp)) {
            if(done.from.isNotEmpty()) ReviewLine("From: ${done.from}")
            ReviewLine("To: "+(recipientName(androidx.compose.ui.platform.LocalContext.current,done.recipient)?.let { "$it\n" } ?: "")+done.recipient)
            ReviewLine("Network fee: ${formatTwist(done.fee)} TWIST")
            ReviewLine("Transaction: ${done.txid}",last=true)
        }
    }
    NavButton(if(copied) "Transaction ID copied" else "Copy transaction ID",TwistIcon.COPY,modifier=Modifier.fillMaxWidth(),arrow=false) { clipboard.setText(androidx.compose.ui.text.AnnotatedString(done.txid)); copied=true }
}

@Composable private fun SendLabel(text: String) = Text(text,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)

@Composable private fun FeeChoice(title: String,detail: String,selected: Boolean,modifier: Modifier,onClick: ()->Unit) {
    Surface(onClick=onClick,shape=RoundedCornerShape(14.dp),color=if(selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border=androidx.compose.foundation.BorderStroke(if(selected) 2.dp else 1.dp,if(selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),modifier=modifier) {
        Column(Modifier.padding(vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            Text(title,fontWeight=FontWeight.Bold,fontSize=14.sp)
            Text(detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun ReviewLine(text: String,bold: Boolean=false,last: Boolean=false) {
    Text(text,fontWeight=if(bold) FontWeight.ExtraBold else FontWeight.Normal,modifier=Modifier.padding(vertical=10.dp))
    if(!last) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
}





/** Only known public validation failures are translated; raw exception text can never reach the UI. */
internal fun sendPreparationMessage(error: Exception): String = when(error.message) {
    "Insufficient confirmed mature funds including fee" -> "Not enough available TWIST for this amount and fee. Incoming payments must confirm; mining rewards need 100 confirmations."
    "Recipient amount is below dust policy" -> "This amount is too small for the network. Increase the amount."
    "Complete recovery scanning first", "Complete recovery scanning before issuing new addresses" -> "Check wallet history on the TwistCoin page before sending from a restored wallet."
    "Another wallet network operation is running" -> "A balance or history check is running. Wait for it to finish, then prepare again."
    "Chain changed during account scan" -> "A new block arrived during the check. Prepare the payment again."
    "Direct wallet synchronization timed out; public cache will be checked on retry" -> "Still downloading TwistCoin block history. Progress is kept: tap Prepare review again to continue."
    "Public nodes have not finished synchronizing; refresh the wallet", "Node reports newer blocks; refresh the wallet", "Chain changed; refresh the wallet" -> "New blocks arrived while checking. Tap Prepare review again."
    "Nothing to consolidate" -> "Nothing to merge yet. At least two mature payments are needed; mining rewards mature after 100 blocks."
    SpendPlanner.TOO_MANY_INPUTS -> "This amount needs more coins than fit in one payment (about 600). Tap Merge small payments first, then send again."
    else -> "Could not prepare Send. Details: ${safeErrorDetail(error)}"
}

/** Short technical reason for support. Long hex strings are removed so no transaction or key data is shown. */
internal fun safeErrorDetail(error: Throwable): String {
    fun clean(t: Throwable): String {
        val text=(t.message ?: "").replace(Regex("[0-9a-fA-F]{16,}"),"[hex]").replace(Regex("tw1[0-9a-z]{20,}"),"[address]")
            .replace(Regex("[^A-Za-z0-9 .,:;'()/_%-]"),"").trim().take(140)
        return t.javaClass.simpleName+(if(text.isEmpty()) "" else ": $text")
    }
    val cause=error.cause?.takeIf { it!==error }
    return clean(error)+(cause?.let { " / caused by "+clean(it) } ?: "")
}






/** Shows a TwistCoin payment in Activity straight away; a payment to one of the wallet's own addresses shows as a move. */
private fun recordLocalTwist(context: android.content.Context, txid: String, review: PreparedSend, unknown: Boolean=false) {
    runCatching {
        val target=review.recipient.text
        val own=target==review.change.text || (PublicAccountStore(context).read()?.let { account ->
            val indices=AddressIndexStore(context,account.walletId).read()
            (0..maxOf(indices.receive,1)+20).any { account.address(0,it).text==target } || (0..indices.change+1).any { account.address(1,it).text==target }
        } ?: false)
        LocalSends.record(context,"TWIST",HistoryItem(txid,0,false,0,if(own) -review.plan.fee else -(review.plan.amount+review.plan.fee),null,
            review.recipient.text,external=!own,moved=if(own) review.plan.amount else null,outcomeUnknown=unknown))
    }
}
