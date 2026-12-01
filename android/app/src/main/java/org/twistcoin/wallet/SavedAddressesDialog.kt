package org.twistcoin.wallet

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun SavedAddressesDialog(entries: List<WatchedAddress>, input: String, onSave: (String,String) -> String?, onRemove: (String) -> Unit, onSelect: (String) -> Unit, onClose: () -> Unit) {
    var address by rememberSaveable(input) { mutableStateOf(input) }
    var name by rememberSaveable(input) { mutableStateOf(entries.firstOrNull { it.address == runCatching { WatchAddress.parse(input).text }.getOrNull() }?.name ?: "") }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
      Surface(Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text("Saved public addresses", style = MaterialTheme.typography.titleLarge)
          Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Saved public addresses appear on the Watch page.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(address,{ address=it; message=null },label={ Text("Address to track") },modifier=Modifier.fillMaxWidth())
            OutlinedTextField(name,{ name = it; message = null }, label = { Text("Address name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { message = onSave(address,name) ?: "Address saved." }) { Text("Save address") }
            Button(onClick = { val error=onSave(address,name); if(error==null) onSelect(WatchAddress.parse(address).text) else message=error }) { Text("Save and view") }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            HorizontalDivider()
            if (entries.isEmpty()) Text("No saved addresses yet.")
            entries.forEach { entry ->
                Text(entry.name, style = MaterialTheme.typography.titleSmall)
                Text(entry.address, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { onSelect(entry.address) }) { Text("Load address") }
                    TextButton(onClick = { onRemove(entry.address); message = "Removed from saved addresses." }) { Text("Remove") }
                }
                HorizontalDivider()
            }
            Text("Up to ${WatchList.LIMIT} addresses. Removing an entry only removes this local bookmark.", style = MaterialTheme.typography.bodySmall)
          }
          TextButton(onClick = onClose) { Text("Close") }
        }
      }
    }
}

@Composable
internal fun AddTrackedAddressDialog(onSave: (String,String)->String?, onSelect: (String)->Unit, onClose: ()->Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val scanner=androidx.activity.compose.rememberLauncherForActivityResult(WalletScanContract()) { result ->
        result.contents?.let { value ->
            val scanned=scannedWatchAddress(value)
            if(scanned==null) error="This QR code is not a TwistCoin, Bitcoin or Bitcoin Cash address." else { address=scanned; error=null }
        }
    }
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth(0.95f).heightIn(max=520.dp),shape=MaterialTheme.shapes.large) {
            Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text("Add address to track",style=MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(name,{ name=it; error=null },label={ Text("Name") },singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(address,{ address=it; error=null },label={ Text("Address to track") },modifier=Modifier.fillMaxWidth(),maxLines=3)
                    OutlinedButton(onClick={
                        runCatching { walletExternalLaunch { scanner.launch(com.journeyapps.barcodescanner.ScanOptions().setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE).setPrompt("Scan a public address").setBeepEnabled(false).setBarcodeImageEnabled(false).setOrientationLocked(false)) } }.onFailure { error="Camera unavailable. You can paste an address." }
                    }) { QrScanIcon(); Spacer(Modifier.width(8.dp)); Text("Scan QR code") }
                    error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                    TextButton(onClick=onClose) { Text("Cancel") }
                    Button(onClick={
                        val failure=onSave(address,name)
                        if(failure==null) onSelect(WatchAddress.parse(address).text) else error=failure
                    },enabled=address.isNotBlank() && name.isNotBlank()) { Text("Save and view") }
                }
            }
        }
    }
}
