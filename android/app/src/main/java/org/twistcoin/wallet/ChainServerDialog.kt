package org.twistcoin.wallet

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Bitcoin & Bitcoin Cash servers: use your own Electrum server (Fulcrum, electrs…) instead of public ones. */
@Composable internal fun ChainServerDialog(onClose: ()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var chain by remember { mutableStateOf(Chain.BTC) }
    var saved by remember(chain) { mutableStateOf(ChainServerSettings.read(context,chain)) }
    var host by remember(chain) { mutableStateOf(saved?.endpoint?.host ?: "") }
    var port by remember(chain) { mutableStateOf(saved?.endpoint?.port?.toString() ?: "50002") }
    var security by remember(chain) { mutableStateOf(saved?.security ?: ServerSecurity.TRUSTED) }
    var fallback by remember(chain) { mutableStateOf(saved?.fallback ?: false) }
    var pending by remember(chain) { mutableStateOf<String?>(null) }   // certificate fingerprint waiting for approval
    var status by remember(chain) { mutableStateOf<String?>(null) }
    var failed by remember(chain) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun endpoint(): FulcrumEndpoint? = runCatching { FulcrumEndpoint(host.trim(),port.trim().toInt()) }.getOrNull()
    fun test(pin: String?) {
        val target=endpoint() ?: run { status="Check the server address and port."; failed=true; return }
        busy=true; status="Testing…"; failed=false
        scope.launch {
            val existingPin=pin ?: saved?.takeIf { it.endpoint==target && it.security==ServerSecurity.PINNED }?.pin
            val server=if(security==ServerSecurity.PINNED && existingPin==null) null else ChainServer(target,security,existingPin,fallback)
            val result=withContext(Dispatchers.IO) { ChainServers.test(chain,server,target,security) }
            busy=false
            when(result) {
                is ChainServers.Test.NewCertificate -> { pending=result.fingerprint; status=null }
                is ChainServers.Test.Failed -> { status=result.reason; failed=true }
                is ChainServers.Test.Ok -> {
                    val toSave=server ?: ChainServer(target,security,null,fallback)
                    runCatching { ChainServerSettings.save(context,chain,toSave); ChainCache.markStale(context,chain) }
                        .onSuccess { saved=toSave; pending=null; failed=false
                            status="Connected · block ${"%,d".format(result.height)}. Saved: ${chain.title} now uses your server." }
                        .onFailure { status="Could not save the setting."; failed=true }
                }
            }
        }
    }

    AlertDialog(onDismissRequest=onClose,title={ Text("Your own server") },text={
        Column(Modifier.verticalScroll(rememberScrollState()).testTag("chain-server"),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("Use your own node's Electrum server (Fulcrum, electrs or ElectrumX) so your addresses are only seen by your server.",
                style=MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Chain.values().forEach { c -> FilterChip(selected=chain==c,onClick={ chain=c },label={ Text(c.title) },leadingIcon={ CoinIcon(c,18.dp) }) }
            }
            Text(saved?.let { "${chain.title} uses your server: ${it.endpoint.host}:${it.endpoint.port}" } ?: "${chain.title} uses public servers.",
                fontWeight=FontWeight.Bold)
            OutlinedTextField(host,{ host=it.trim(); pending=null },label={ Text("Server address") },placeholder={ Text("e.g. 192.168.1.20 or umbrel.local") },
                singleLine=true,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(port,{ port=it.filter(Char::isDigit).take(5); pending=null },label={ Text("Port") },singleLine=true,
                keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
            Text("Connection",fontWeight=FontWeight.Bold)
            listOf(ServerSecurity.TRUSTED to ("Secure, normal certificate" to "Usually port 50002"),
                ServerSecurity.PINNED to ("Secure, its own certificate" to "Self-made certificate (most home nodes). You approve it once."),
                ServerSecurity.PLAIN to ("No encryption" to "Usually port 50001. Only on your home network.")).forEach { (mode,text) ->
                Row(Modifier.fillMaxWidth().selectable(selected=security==mode,role=Role.RadioButton) {
                        if(security!=mode) { if(port==(if(security==ServerSecurity.PLAIN) "50001" else "50002")) port=if(mode==ServerSecurity.PLAIN) "50001" else "50002"
                            security=mode; pending=null } },
                    verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(selected=security==mode,onClick=null)
                    Column(Modifier.padding(start=8.dp)) {
                        Text(text.first,fontWeight=FontWeight.SemiBold)
                        Text(text.second,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Public servers as backup",fontWeight=FontWeight.SemiBold)
                    Text("If your server can't be reached. Off keeps your addresses private to your server.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked=fallback,onCheckedChange={ fallback=it; saved?.let { s -> runCatching { ChainServerSettings.save(context,chain,s.copy(fallback=it)); saved=s.copy(fallback=it) } } })
            }
            pending?.let { fp ->
                Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("Check this is your server's certificate",fontWeight=FontWeight.Bold)
                        Text("Compare it with the SHA-256 fingerprint your node shows. Approve only if they match.",style=MaterialTheme.typography.bodySmall)
                        Text(ChainServers.readable(fp),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                        Button(onClick={ test(fp) },enabled=!busy,shape=RoundedCornerShape(12.dp)) { Text("They match: approve and test") }
                    }
                }
            }
            status?.let { Text(it,color=if(failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.bodySmall,fontWeight=FontWeight.Bold) }
            Button(onClick={ test(null) },enabled=!busy && host.isNotBlank(),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(14.dp)) {
                if(busy) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp) else Text("Test and use this server",fontWeight=FontWeight.Bold)
            }
            if(saved!=null) OutlinedButton(onClick={ runCatching { ChainServerSettings.clear(context,chain); ChainCache.markStale(context,chain) }; saved=null; status="${chain.title} uses public servers again."; failed=false },
                modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp)) { Text("Use public servers") }
        }
    },confirmButton={ OutlinedButton(onClick=onClose,shape=RoundedCornerShape(14.dp)) { Text("Close",fontWeight=FontWeight.Bold) } })
}
