package org.twistcoin.wallet

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LocalWalletDialog(onAddress: (String) -> Unit, onClose: () -> Unit, entropyProvider: () -> ByteArray = WalletEntropy::generate, onSend: ()->Unit = {}, initialReceive: Boolean = false, initialNewReceive: Boolean = false) {
    val context = LocalContext.current
    val vault = remember { WalletVault(context) }
    val scope = rememberCoroutineScope()
    // Private app recovery convention, NOT an assigned SLIP44 coin type.
    var descriptor by remember { mutableStateOf(RecoveryDescriptor(8433)) }
    var recoverySettingsInput by remember { mutableStateOf("") }
    var entropy by remember { mutableStateOf<ByteArray?>(null) }
    var words by remember { mutableStateOf<List<String>>(emptyList()) }
    var challenge by remember { mutableStateOf<RecoveryConfirmation?>(null) }
    var answers by remember { mutableStateOf(List(3) { "" }) }
    var acknowledged by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var recoveryInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var syncHeight by remember { mutableStateOf<Int?>(null) }
    val syncProgress: (Int)->Unit = { height -> scope.launch { syncHeight=height } }
    var message by remember { mutableStateOf<String?>(null) }
    var existing by remember { mutableStateOf(vault.exists()) }
    var completedAddress by remember { mutableStateOf<String?>(null) }
    var completedRestore by remember { mutableStateOf(false) }
    var viewingBackup by remember { mutableStateOf(false) }
    var newReceive by remember { mutableStateOf(initialNewReceive) }
    var scanRequested by remember { mutableStateOf(false) }
    var overviewRequested by remember { mutableStateOf(false) }
    var overview by remember { mutableStateOf<AccountOverview?>(null) }
    var sendStatuses by remember { mutableStateOf<Map<String,BroadcastStatus>>(emptyMap()) }
    val serverSettings=remember { FulcrumSettings(context) }
    var serverHost by remember { mutableStateOf(serverSettings.read()?.host ?: "") }
    var serverPort by remember { mutableStateOf((serverSettings.read()?.port ?: 50002).toString()) }
    var backupDescriptor by remember { mutableStateOf<RecoveryDescriptor?>(null) }
    var backupRangeAvailable by remember { mutableStateOf(false) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && existing && words.isNotEmpty()) {
                words = emptyList(); backupDescriptor = null; viewingBackup = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) { onDispose { entropy?.fill(0); challenge?.close(); words = emptyList(); answers = emptyList(); recoveryInput = "" } }
    val authentication = rememberLauncherForActivityResult(WalletCredentialContract()) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            busy = false; message = "Device unlock was cancelled. No wallet changes were made."
        } else {
            val pendingEntropy = entropy?.copyOf()
            val pendingWords = words.toList()
            val pendingDescriptor = descriptor
            val backupRequested = viewingBackup
            val receiveRequested = newReceive
            val restoreRequested = restoring
            val recoveryScan = scanRequested
            val balanceRequested=overviewRequested
            scope.launch {
            try {
                if(existing && balanceRequested) {
                    val result=withContext(Dispatchers.IO) {
                        
                        val account=vault.unlockWallet().use { unlocked -> WalletDerivation.publicAccount(WalletEntropy.recoveryWords(unlocked.entropy),unlocked.descriptor.coinType) }.also { runCatching { PublicAccountStore(context).save(it) } }
                        WalletNetwork.use(context,account,progress=syncProgress) { connection ->
                            val statuses=BroadcastReconciliation(BroadcastJournal(context),connection::call).check()
                            AccountOverviewRepository(context,connection::call).load(account) to statuses
                        }
                    }
                    overview=result.first; sendStatuses=result.second; message=null
                    return@launch
                }
                if(existing && recoveryScan) {
                    withContext(Dispatchers.IO) {
                        
                        val account=vault.unlockWallet().use { unlocked -> WalletDerivation.publicAccount(WalletEntropy.recoveryWords(unlocked.entropy),unlocked.descriptor.coinType) }.also { runCatching { PublicAccountStore(context).save(it) } }
                        val discovered=WalletNetwork.recover(context,account,syncProgress)
                        WalletAddressManager.completeDiscovery(context,account.walletId,discovered)
                        discovered
                    }
                    completedAddress=null
                    message="Wallet history check complete. Your restored wallet is ready to receive payments and create new receiving addresses."
                    return@launch
                }
                if (existing && backupRequested) {
                    val recovered = withContext(Dispatchers.IO) {
                        vault.unlockWallet().use { unlocked ->
                            val phrase=WalletEntropy.recoveryWords(unlocked.entropy)
                            val account=WalletDerivation.publicAccount(phrase,unlocked.descriptor.coinType)
                            val settings=readRecoveryBackupSettings(context,account.walletId,unlocked.descriptor)
                            Triple(phrase,settings.first,settings.second)
                        }
                    }
                    words = recovered.first
                    backupDescriptor = recovered.second
                    backupRangeAvailable = recovered.third
                    message = null
                    return@launch
                }
                val address = withContext(Dispatchers.IO) {
                    if (existing) vault.unlockWallet().use { unlocked ->
                        val phrase=WalletEntropy.recoveryWords(unlocked.entropy)
                        runCatching { PublicAccountStore(context).save(WalletDerivation.publicAccount(phrase,unlocked.descriptor.coinType)) }
                        if(receiveRequested) WalletAddressManager.reserve(context,phrase,unlocked.descriptor,0).text
                        else if(initialReceive) WalletAddressManager.currentReceive(context,WalletDerivation.publicAccount(phrase,unlocked.descriptor.coinType)).text
                        else WalletDerivation.address(phrase,unlocked.descriptor.coinType,0,0).text
                    } else {
                        val secret = pendingEntropy ?: error("Creation expired")
                        val address = WalletDerivation.address(pendingWords,pendingDescriptor.coinType,0,0).text
                        vault.createWallet(secret,pendingDescriptor)
                        WalletAddressManager.initialize(context,pendingWords,pendingDescriptor,restoreRequested)
                        runCatching { PublicAccountStore(context).save(WalletDerivation.publicAccount(pendingWords,pendingDescriptor.coinType)) }
                        address
                    }
                }
                entropy?.fill(0); entropy = null; challenge?.close(); challenge = null; words = emptyList()
                if (!existing) {
                    existing=true
                    completedRestore=restoreRequested
                    completedAddress=address
                } else {
                    onAddress(address); onClose()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
            } catch (error: Exception) {
                existing = vault.exists()
                message = if(balanceRequested) "Could not update wallet totals. Check the network connection and complete recovery scanning if needed."
                    else if(recoveryScan) "Could not complete recovery scanning. Check the network connection and try again. Address counters were preserved."
                    else if(receiveRequested || initialReceive) "Could not load a receiving address. If you restored this wallet, use Scan restored wallet first. Otherwise try phone unlock again."
                    else "Could not unlock or store the wallet. Try device unlock again. If its key is unavailable, recovery words are needed."
            } finally { pendingEntropy?.fill(0); busy = false }
            }
        }
    }
    fun requestUnlock() {
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!keyguard.isDeviceSecure) { message = "Set a screen lock on this device before creating a wallet."; return }
        @Suppress("DEPRECATION")
        val intent = keyguard.createConfirmDeviceCredentialIntent("Unlock Braid Wallet","Confirm your device screen lock")
        if (intent == null) { message = "Device unlock is unavailable."; return }
        busy = true
        try { authentication.launch(intent) } catch (error: Exception) { WalletExternalScreen.finish(); busy = false; message = "Device unlock is unavailable." }
    }
    LaunchedEffect(Unit) { if(existing && initialReceive) requestUnlock() }
    Dialog(onDismissRequest = { if (!busy) onClose() },properties = DialogProperties(usePlatformDefaultWidth=false,securePolicy=ScreenCapture.policy)) {
        Surface(Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f),shape=MaterialTheme.shapes.large) {
            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(if (completedAddress!=null) { if(completedRestore) "Wallet restored" else "Wallet created" } else if (existing) "My local wallet" else if(restoring) "Restore wallet" else "Create a wallet",style=MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("Transactions require your review and phone unlock.")
                    if (completedAddress!=null) {
                        Text(if(completedRestore) "Your backup has been restored and saved on this phone. Compare the receiving address with your saved address to confirm it is the same wallet." else "Your wallet has been saved on this phone. Keep your paper words and recovery settings safe.")
                        Text("Receiving address: ${completedAddress!!}")
                        if(completedRestore) {
                            Text("Next: check wallet history. The app checks your receiving and change addresses for past payments so it can recover the balance and continue issuing addresses safely. This needs an internet connection; your recovery words stay on this phone.")
                            Button(onClick={ overviewRequested=false; scanRequested=true; viewingBackup=false; newReceive=false; requestUnlock() },enabled=!busy) { Text("Check wallet history") }
                        }
                        Button(onClick={ onAddress(completedAddress!!); onClose() }) { Text("Show receiving address and QR") }
                    } else if (existing && viewingBackup && words.isNotEmpty()) {
                        Text("Recovery backup",style=MaterialTheme.typography.titleMedium)
                        Text("Write these words down privately. Anyone with them can control the funds.")
                        words.forEachIndexed { index,word -> Text("${index+1}. $word") }
                        Text("Also record: ${backupDescriptor?.accountPath}; native SegWit; empty passphrase. Copy the recovery settings to preserve the issued address range.")
                        Text("Refresh this settings backup after issuing more addresses. It contains public settings only; keep your recovery words separately and privately.")
                        if(!backupRangeAvailable) Text("The latest address range could not be read. Your recovery words remain valid; restoring may need a wider address scan.")
                        TextButton(onClick={ backupDescriptor?.let { copyRecoverySettings(context,it) } },enabled=!busy) { Text("Copy recovery settings") }
                        TextButton(onClick={ words=emptyList(); backupDescriptor=null; viewingBackup=false },enabled=!busy) { Text("Hide recovery words") }
                    } else if (existing) {
                        Text("Your wallet is encrypted on this device. Unlock to load its first receiving address.")
                        OutlinedButton(onClick=onSend,enabled=!busy) { Text("Send TWIST") }
                        Button(onClick={ overviewRequested=false; scanRequested=false; viewingBackup=false; newReceive=false; requestUnlock() },enabled=!busy) { Text("Unlock wallet") }
                        OutlinedButton(onClick={ overviewRequested=false; scanRequested=false; viewingBackup=false; newReceive=true; requestUnlock() },enabled=!busy) { Text("New receiving address") }
                        TextButton(onClick={ overviewRequested=false; scanRequested=false; viewingBackup=true; requestUnlock() },enabled=!busy) { Text("View recovery backup") }
                        OutlinedButton(onClick={ overviewRequested=true; scanRequested=false; viewingBackup=false; newReceive=false; requestUnlock() },enabled=!busy) { Text("Update wallet totals") }
                        overview?.let { totals ->
                            Text("Wallet totals · block ${totals.tip}",style=MaterialTheme.typography.titleMedium)
                            Text("Confirmed: ${formatTwist(totals.confirmed)} TWIST")
                            Text("Immature mining rewards: ${formatTwist(totals.immature)} TWIST")
                            Text("Pending: ${formatTwist(totals.pending)} TWIST")
                            Text("Reserved for submitted Sends: ${formatTwist(totals.reserved)} TWIST")
                            Text("Available before fees: ${formatTwist(totals.available)} TWIST")
                            Text("${totals.history.size} transactions across issued wallet addresses")
                            totals.history.take(10).forEach { (id,height) -> Text("${id.take(16)}… · ${if(height>0) "block $height" else "pending"}") }
                            if(sendStatuses.size > 100) Text("Showing 100 of ${sendStatuses.size} saved Sends")
                            sendStatuses.entries.take(100).forEach { (id,status) -> Text("${id.take(16)}… · ${if(status==BroadcastStatus.UNKNOWN) "Send outcome unknown — do not retry" else "Transaction observed"}") }
                        }
                        Text("Connects directly to public TwistCoin nodes. Your home node is not used.")
                        TextButton(onClick={ serverSettings.usePublicNodes(); serverHost=""; message="Public node connection selected." },enabled=!busy) { Text("Use public nodes") }
                        Text("Optional alternate wallet server (encrypted connection)")
                        OutlinedTextField(serverHost,{ serverHost=it },label={ Text("Server hostname") },enabled=!busy,singleLine=true)
                        OutlinedTextField(serverPort,{ serverPort=it },label={ Text("Server port") },enabled=!busy,singleLine=true)
                        TextButton(onClick={
                            try { serverSettings.save(FulcrumEndpoint(serverHost.trim(),serverPort.toInt())); message="Server settings saved. Connection has not yet been checked." }
                            catch(error: Exception) { message="Enter a hostname and a port between 1 and 65535." }
                        },enabled=!busy) { Text("Save server") }
                        Text("After restoring a backup, use Scan restored wallet to check past payments and find where to continue issuing addresses. This does not send coins or share your recovery words.")
                        OutlinedButton(onClick={ overviewRequested=false; scanRequested=true; viewingBackup=false; newReceive=false; requestUnlock() },enabled=!busy) { Text("Scan restored wallet") }
                    } else if (restoring && words.isEmpty()) {
                        Text("Restore a Braid Wallet (formerly Twist Wallet) recovery v1 backup: 24 English words and an empty passphrase. Without saved recovery settings, the path is m/84'/8433'/0'. Other wallet formats are not supported.")
                        OutlinedTextField(recoverySettingsInput,{ recoverySettingsInput=it.take(4097); message=null },label={ Text("Saved recovery settings (optional)") },modifier=Modifier.fillMaxWidth(),enabled=!busy)
                        OutlinedTextField(recoveryInput,{ recoveryInput=it; message=null },label={ Text("24 recovery words") },
                            supportingText={ Text("Enter all 24 words in order, separated by spaces. New lines also work. Do not include numbers or commas.") },modifier=Modifier.fillMaxWidth(),enabled=!busy,
                            singleLine=false,minLines=3,
                            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled=false,
                                keyboardType=androidx.compose.ui.text.input.KeyboardType.Text,
                                imeAction=androidx.compose.ui.text.input.ImeAction.None))
                        Button(onClick={
                            val recoveredDescriptor=try { if(recoverySettingsInput.isBlank()) RecoveryDescriptor(8433) else RecoveryDescriptor.decode(recoverySettingsInput) }
                                catch(error: Exception) { message="Recovery settings are invalid or belong to an unsupported wallet format."; return@Button }
                            try {
                                val restored = WalletEntropy.restoreText(recoveryInput)
                                descriptor=recoveredDescriptor
                                entropy = restored
                                words = WalletEntropy.recoveryWords(restored)
                                challenge = RecoveryConfirmation(words)
                                answers=List(3) { "" }; acknowledged=false
                                recoveryInput = ""
                                message = null
                            } catch (error: Exception) { message = "Recovery words are invalid. Check all 24 words and their order." }
                        },enabled=!busy && recoveryInput.isNotBlank()) { Text("Validate recovery words") }
                        TextButton(onClick={ restoring=false; recoveryInput=""; message=null },enabled=!busy) { Text("Back to creation") }
                    } else if (words.isEmpty()) {
                        Text("Creates 24 recovery words on this device. Anyone with these words can control the funds. They are never sent to a server.")
                        Button(onClick={
                            descriptor=RecoveryDescriptor(8433)
                            entropy = entropyProvider()
                            words = WalletEntropy.recoveryWords(entropy!!)
                            challenge = RecoveryConfirmation(words)
                            answers=List(3) { "" }; acknowledged=false
                        },enabled=!busy) { Text("Generate recovery words") }
                        TextButton(onClick={ restoring=true },enabled=!busy) { Text("Restore existing backup") }
                    } else {
                        Text(if(restoring) "Backup validated. Review your existing paper backup below, then confirm to save the restored wallet." else "Write down every word in order. Do not share them. Uninstalling the app can remove access to the local wallet.")
                        if(!acknowledged) Text("Check each numbered word against your paper. Look carefully at neighbouring words: make sure you have not copied one twice or skipped one. Repeated words can be valid; your paper must match the list exactly.")
                        if(!acknowledged) words.forEachIndexed { index,word -> Text("${index+1}. $word") }
                        Text("Also record: ${descriptor.accountPath}; native SegWit; empty passphrase. This wallet-specific path is not an official TwistCoin coin-type registration.")
                        TextButton(onClick={ copyRecoverySettings(context,descriptor) },enabled=!busy) { Text("Copy recovery settings") }
                        Row { Checkbox(acknowledged,{ acknowledged=it },enabled=!busy); Text("I checked each word against my paper and recorded the recovery settings.") }
                        if(acknowledged) Text("Enter these three randomly chosen words from your paper. This spot check cannot catch every copying mistake; the full paper review matters.")
                        if(acknowledged) challenge?.positions?.forEachIndexed { index,position ->
                            OutlinedTextField(answers[index],{ value -> answers=answers.toMutableList().apply { this[index]=value } },label={ Text("Word $position") },enabled=!busy,singleLine=true,
                                isError=answers[index].isNotBlank() && challenge?.matches(index,answers[index])==false,
                                supportingText={ Text(if(answers[index].isBlank()) "Enter the word at number $position, without its number." else if(challenge?.matches(index,answers[index])==true) "Matches." else "Does not match word $position. Untick the paper review box to see the words again.") },
                                keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled=false))
                        }
                        Button(onClick={ requestUnlock() },enabled=!busy && acknowledged && challenge?.verify(answers)==true) { Text(if (restoring) "Confirm backup and restore" else "Confirm backup and create") }
                    }
                    message?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                    if (busy) {
                        syncHeight?.let { Text("Checking public blocks · $it") }
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                TextButton(onClick=onClose,enabled=!busy) { Text("Close") }
            }
        }
    }
}

/** Copies only public derivation settings. Recovery words never enter this clipboard path. */
internal fun copyRecoverySettings(context: Context, descriptor: RecoveryDescriptor) {
    val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Braid Wallet recovery settings",descriptor.encode()))
}

/** Public counter damage must never prevent an authenticated recovery-word backup. */
internal fun readRecoveryBackupSettings(context: Context, walletId: String, descriptor: RecoveryDescriptor): Pair<RecoveryDescriptor,Boolean> {
    val indices=try {
        val store=AddressIndexStore(context,walletId)
        if(store.exists()) store.read() else null
    } catch(error: Exception) { null }
    return descriptor.withIssuedRange(indices ?: AddressIndices()) to (indices!=null)
}








