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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

@Composable
internal fun ImportedKeyDialog(onImported: (String,String)->String?,onView: (String)->Unit,onClose: ()->Unit, balanceLoader: (suspend (TwistAddress)->AccountOverview)? = null, onSend: ((ImportedKeyEntry)->Unit)? = null) {
    val context=LocalContext.current
    val vault=remember { ImportedKeyVault(context) }
    val scope=rememberCoroutineScope()
    val initialEntries=remember { runCatching { vault.entries() } }
    var entries by remember { mutableStateOf(initialEntries.getOrDefault(emptyList())) }
    // Private text and decoded keys must never use rememberSaveable / instance state.
    var input by remember { mutableStateOf("") }
    var candidate by remember { mutableStateOf<ImportedPrivateKey?>(null) }
    var backup by remember { mutableStateOf("") }
    var showInput by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("Imported wallet") }
    var previewBalances by remember { mutableStateOf<Map<String,Long?>>(emptyMap()) }
    var previewChecking by remember { mutableStateOf(false) }
    var selectedChecking by remember { mutableStateOf(false) }
    val balanceChecking=previewChecking || selectedChecking
    var balanceFailed by remember { mutableStateOf(false) }
    var refreshBalance by remember { mutableStateOf(0) }
    var kind by remember { mutableStateOf(ImportedAddressKind.NATIVE) }

    var selected by remember { mutableStateOf<ImportedKeyEntry?>(initialEntries.getOrDefault(emptyList()).firstOrNull()) }
    var backupRequested by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(if(initialEntries.isFailure) "Imported-wallet records could not be read. They have been kept; do not clear app data." else null) }
    var totals by remember { mutableStateOf<AccountOverview?>(null) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var sendEntry by remember { mutableStateOf<ImportedKeyEntry?>(null) }
    fun clearPrivate() { input=""; candidate?.close(); candidate=null; backup=""; showInput=false }
    fun preview(text: String) {
        clearPrivate(); selected=null; totals=null
        try {
            candidate=ImportedPrivateKey.parse(text)
            kind=if(candidate!!.compressed) ImportedAddressKind.NATIVE else ImportedAddressKind.LEGACY
            message=null
        } catch(error:Exception) { message="Invalid TwistCoin mainnet WIF private key. Check its complete text, network and checksum." }
    }
    suspend fun balance(address: TwistAddress): AccountOverview = balanceLoader?.invoke(address)
        ?: withContext(Dispatchers.IO) { loadImportedBalance(context,address) }
    /**
     * Preview only: which of the key's addresses holds coins. The public explorer answers in a second or two, so it is
     * tried first. Only if it can't answer does this fall back to the full direct-node check, which downloads every
     * TwistCoin block for a never-seen address and can take minutes. Spending always uses the full check.
     */
    val fallbackTurn=remember { kotlinx.coroutines.sync.Mutex() }
    suspend fun previewBalance(address: TwistAddress): Long {
        balanceLoader?.let { loader -> return loader(address).let { it.confirmed+it.pending } }
        return withContext(Dispatchers.IO) {
            try {
                val explorer=ExplorerRepository()
                val snapshot=explorer.loadBalance(address,explorer.checkedTip())
                snapshot.confirmedWisps+(snapshot.pendingWisps ?: 0L)
            } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
            // The direct check allows one network job at a time, so fallbacks take turns.
            catch(error:Exception) { fallbackTurn.withLock { loadImportedBalance(context,address).let { it.confirmed+it.pending } } }
        }
    }
    LaunchedEffect(candidate) {
        previewBalances=emptyMap()
        val key=candidate ?: return@LaunchedEffect
        val addresses=(if(key.compressed) ImportedAddressKind.entries else listOf(ImportedAddressKind.LEGACY)).associateWith { key.address(it) }
        previewChecking=true
        try {
            // Both address formats are looked up at the same time rather than one after the other.
            val values=kotlinx.coroutines.coroutineScope {
                addresses.map { (format,address) -> format to async {
                    try { previewBalance(address) } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled } catch(error:Exception) { null }
                } }.map { (format,job) -> format to job.await() }
            }
            previewBalances=values.associate { (format,value) -> addresses.getValue(format).text to value }
            values.firstOrNull { (_,value) -> value!=null && value>0 }?.let { (format,_) -> kind=format }
        } finally { previewChecking=false }
    }
    LaunchedEffect(selected,refreshBalance) {
        totals=null; balanceFailed=false
        val entry=selected ?: return@LaunchedEffect
        selectedChecking=true
        try { totals=balance(TwistAddress.parse(entry.address)) }
        catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
        catch(error:Exception) { balanceFailed=true }
        finally { selectedChecking=false }
    }
    val scanner=rememberLauncherForActivityResult(WalletScanContract()) { result ->
        val contents=result.contents
        busy=false
        if(contents==null) {
            clearPrivate()
            message=if(result.originalIntent?.getBooleanExtra(com.google.zxing.client.android.Intents.Scan.MISSING_CAMERA_PERMISSION,false)==true)
                "Camera permission was not granted. You can still type the private key." else "Scan cancelled. No private key was imported."
        } else preview(contents)
    }
    val lifecycleOwner=androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer=androidx.lifecycle.LifecycleEventObserver { _,event ->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                backup=""; input=""; showInput=false
                if(!busy) { candidate?.close(); candidate=null }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); clearPrivate() }
    }
    val authentication=rememberLauncherForActivityResult(WalletCredentialContract()) { result ->
        if(result.resultCode!=Activity.RESULT_OK) { clearPrivate(); busy=false; message="Phone unlock cancelled. No private key was imported or shown." }
        else {
            val pending=candidate; val pendingKind=kind; val pendingName=name; val entry=selected; val viewing=backupRequested
            scope.launch {
                try {
                    if(viewing) {
                        val address=entry?.address ?: error("Select an imported wallet")
                        val exported=withContext(Dispatchers.IO) { vault.unlock(address).use { it.exportWif() } }
                        backup=if(lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) exported else ""
                        message=null
                    } else {
                        val key=pending ?: error("Private-key preview expired")
                        val saved=withContext(Dispatchers.IO) { vault.import(key,pendingKind) }
                        entries=vault.entries(); selected=saved; totals=null
                        val namingError=onImported(saved.address,pendingName)
                        message=if(namingError==null) "Private key imported and encrypted on this phone. Your existing wallet was kept." else "Private key saved. Its address could not be added to Saved addresses; use Open address below."
                    }
                } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
                catch(error:Exception) { message="Could not import or unlock this private key. Check device unlock and whether the address is already imported. Existing wallets were kept." }
                finally { pending?.close(); candidate=null; input=""; busy=false }
            }
        }
    }
    fun unlock(viewing: Boolean) {
        val keyguard=context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if(!keyguard.isDeviceSecure) { message="Set a phone screen lock before importing a private key."; return }
        @Suppress("DEPRECATION")
        val intent=keyguard.createConfirmDeviceCredentialIntent("Unlock Braid Wallet",if(viewing) "View imported private-key backup" else "Save imported private key")
        if(intent==null) { message="Phone unlock is unavailable."; return }
        backupRequested=viewing; busy=true
        try { authentication.launch(intent) } catch(error:Exception) { WalletExternalScreen.finish(); busy=false; clearPrivate(); message="Phone unlock is unavailable." }
    }
    Dialog(onDismissRequest={ if(!busy) onClose() },properties=DialogProperties(usePlatformDefaultWidth=false,securePolicy=ScreenCapture.policy)) {
        Surface(Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f),shape=MaterialTheme.shapes.large) {
            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text("Import private key",style=MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {

                    if(backup.isNotEmpty()) {
                        Text("Imported private-key backup",style=MaterialTheme.typography.titleMedium)

                        Text(backup)
                        TextButton(onClick={ backup="" }) { Text("Hide private key") }
                    } else if(candidate==null) {
                        OutlinedButton(onClick={
                            clearPrivate(); busy=true
                            try { walletExternalLaunch { scanner.launch(PrivateKeyCaptureActivity.options()) } }
                            catch(error:Exception) { busy=false; message="Camera scanner is unavailable. You can still type the private key." }
                        },enabled=!busy) { Text("Scan QR code") }

                        OutlinedTextField(input,{ input=it; message=null },label={ Text("Private key (WIF)") },modifier=Modifier.fillMaxWidth(),enabled=!busy,singleLine=true,
                            visualTransformation=if(showInput) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false))
                        TextButton(onClick={ showInput=!showInput },enabled=!busy) { Text(if(showInput) "Hide entered key" else "Show entered key") }
                        Button(onClick={
                            preview(input)
                        },enabled=!busy && input.isNotBlank()) { Text("Check key and show addresses") }
                    } else {
                        Text("Public address",style=MaterialTheme.typography.titleMedium)
                        val formats=if(candidate!!.compressed) ImportedAddressKind.entries else listOf(ImportedAddressKind.LEGACY)
                        listOf(kind).forEach { format ->
                            val address=candidate!!.address(format).text
                            Text(address)
                            val value=previewBalances[address]
                            Text(if(value!=null) "Balance: ${formatTwist(value)} TWIST" else if(address in previewBalances) "Balance unavailable" else "Checking balance…")
                        }
                        if(formats.size>1) TextButton(onClick={ kind=if(kind==ImportedAddressKind.NATIVE) ImportedAddressKind.LEGACY else ImportedAddressKind.NATIVE },enabled=!busy && !balanceChecking) { Text("Other address") }
                        OutlinedTextField(name,{ name=it },label={ Text("Wallet name") },singleLine=true,enabled=!busy)
                        val validName=name.trim().let { it.length in 1..40 && it.none(Char::isISOControl) }
                        Button(onClick={ unlock(false) },enabled=!busy && !balanceChecking && validName) { Text("Unlock phone and import") }
                        TextButton(onClick={ clearPrivate() },enabled=!busy) { Text("Cancel key preview") }
                    }
                    if(entries.isNotEmpty()) {
                        HorizontalDivider(); Text("Imported wallets",style=MaterialTheme.typography.titleMedium)
                        entries.forEach { entry ->
                            TextButton(onClick={ selected=entry; totals=null; backup="" },enabled=!busy) { Text(entry.address) }
                        }
                    }
                    selected?.let { entry ->
                        Text("Selected imported wallet",style=MaterialTheme.typography.titleMedium)
                        Text(entry.address)
                        TextButton(onClick={ onView(entry.address); onClose() },enabled=!busy) { Text("View on Watch page") }
                        Text(if(totals!=null) "Balance: ${formatTwist(totals!!.confirmed+totals!!.pending)} TWIST" else if(balanceFailed) "Balance unavailable" else "Checking balance…",style=MaterialTheme.typography.titleMedium)
                        totals?.let { total ->
                            if(total.immature>0) Text("Mining rewards waiting to become spendable: ${formatTwist(total.immature)} TWIST")
                            if(total.available!=total.confirmed+total.pending) Text("Available to send: ${formatTwist(total.available)} TWIST")
                        }
                        TextButton(onClick={ refreshBalance++ },enabled=!busy && !balanceChecking) { Text("Refresh balance") }
                        TextButton(onClick={ unlock(true) },enabled=!busy) { Text("View private-key backup") }
                        Button(onClick={ clearPrivate(); if(onSend!=null) onSend(entry) else sendEntry=entry },enabled=!busy) { Text("Send from this wallet") }

                    }
                    message?.let { Text(it) }
                    if(busy) { progress?.let { Text("Checking public blocks · $it") }; LinearProgressIndicator(Modifier.fillMaxWidth()) }
                }
                TextButton(onClick=onClose,enabled=!busy) { Text("Close") }
            }
        }
    }
    // Fallback only (the app passes onSend so Send opens full screen in the main window).
    sendEntry?.let { entry -> Dialog(onDismissRequest={},properties=DialogProperties(usePlatformDefaultWidth=false)) { WalletSendDialog(onClose={ sendEntry=null; totals=null },broadcastEnabled=true,imported=entry) } }
}







