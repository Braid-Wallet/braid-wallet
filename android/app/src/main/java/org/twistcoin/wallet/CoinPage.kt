package org.twistcoin.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Chain.color: Color get() = when(this) { Chain.BTC -> Color(0xFFF7931A); Chain.BCH -> Color(0xFF0AC18E) }
/** TwistCoin's colour (from its logo). Coin colours are used lightly: faint washes, thin edges, tab underlines. */
internal val TwistCoinColor = Color(0xFFF4845F)
internal fun coinColor(chain: Chain?): Color = chain?.color ?: TwistCoinColor

/** Round coin badge drawn in code (no third-party logos): orange ₿ for Bitcoin, green ₿ for Bitcoin Cash. */
@Composable internal fun CoinIcon(chain: Chain, size: Dp = 40.dp) {
    Surface(color=chain.color,shape=CircleShape,modifier=Modifier.size(size)) {
        Box(contentAlignment=Alignment.Center) { Text("₿",color=Color.White,fontWeight=FontWeight.ExtraBold,fontSize=(size.value*0.52f).sp) }
    }
}

/** Page for one extra coin: balance and value, Send/Receive, then Activity | Addresses. */
@Composable internal fun CoinPage(chain: Chain, snapshot: ChainSnapshot?, prices: Prices?, busy: Boolean, error: String?,
    importedTotal: Long = 0L, onImportedTotal: (Long)->Unit = {}, onBackup: ()->Unit = {},
    onBack: ()->Unit, onReceive: ()->Unit, onRefresh: ()->Unit, onShowAddress: (String)->Unit, onSend: ()->Unit = {}, onSweep: ()->Unit = {},
    onImportedSend: (ChainKeyEntry,Long?)->Unit = { _,_ -> }) {
    BackHandler { onBack() }
    var selectedTx by remember { mutableStateOf<String?>(null) }
    var breakdown by remember(chain) { mutableStateOf(false) }
    Column(Modifier.testTag("coin-page").fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=onBack,modifier=Modifier.semantics { contentDescription="Back" }) { TwistIconView(TwistIcon.BACK,MaterialTheme.colorScheme.onSurface) }
            Spacer(Modifier.weight(1f))
            OutlinedIconButton(onClick=onRefresh,enabled=!busy,modifier=Modifier.semantics { contentDescription="Update ${chain.title} balance" }) {
                if(busy) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp) else TwistIconView(TwistIcon.REFRESH,MaterialTheme.colorScheme.onSurface,20.dp)
            }
        }
        CoinHeaderCard({ CoinIcon(chain,52.dp) },chain.title,
            status=snapshot?.let { "Updated ${DateText.time(it.at)}"+if(busy) " · updating…" else "" } ?: if(busy) "Loading…" else null,
            amount=snapshot?.let { formatTwistShort(it.shown+importedTotal) },unit=chain.symbol,
            value=snapshot?.let { s -> PriceService.value(prices,chain,maxOf(0L,s.shown)+importedTotal)?.let { PriceService.format(prices!!.currency,it) } },
            accent=chain.color,note=snapshot?.pendingText,onDetails=snapshot?.let { { breakdown=true } })
        if(breakdown && snapshot!=null) ChainBalanceDialog(chain,snapshot,importedTotal,prices) { breakdown=false }
        error?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Button(onClick=onSend,modifier=Modifier.weight(1f).heightIn(min=52.dp),shape=RoundedCornerShape(14.dp)) { Text("Send",fontWeight=FontWeight.Bold) }
            Button(onClick=onReceive,modifier=Modifier.weight(1f).heightIn(min=52.dp),shape=RoundedCornerShape(14.dp),colors=ButtonDefaults.buttonColors(containerColor=solidInk(),contentColor=Color.White)) { Text("Receive",fontWeight=FontWeight.Bold) }
        }
        if(importedTotal>0) Text("Includes ${formatTwistShort(importedTotal)} ${chain.symbol} on imported keys",style=MaterialTheme.typography.bodySmall,
            color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.fillMaxWidth(),textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        ImportedKeysSection(chain,prices,busy,onShowAddress,onImportedSend,onImportedTotal)
        var tab by rememberSaveable(chain) { mutableStateOf(0) }
        WalletTabs(listOf("Activity","Addresses"),tab,accent=chain.color) { tab=it }
        val context=androidx.compose.ui.platform.LocalContext.current
        var labelsVersion by remember { mutableStateOf(0) }
        // Your own names for addresses (shared with TwistCoin address names), otherwise "Address 1" / "Change 1".
        fun nameOf(row: ChainAddressRow) = OwnedLabels.read(context,row.address.text) ?: row.label
        val names=remember(snapshot,labelsVersion) { snapshot?.addresses?.associate { it.address.text to nameOf(it) } ?: emptyMap() }
        var renaming by remember { mutableStateOf<ChainAddressRow?>(null) }
        var showEmpty by remember(chain) { mutableStateOf(false) }
        if(tab==0) Column {
            // Payments just sent from this phone show at once, before the server lists them.
            val shown=snapshot?.let { LocalSends.merge(context,chain.name,it.history) }
            if(shown?.any { it.outcomeUnknown }==true) OutcomeUnknownNote()
            if(snapshot==null) Text(if(busy) "Loading activity…" else "Tap update to load activity.",color=MaterialTheme.colorScheme.onSurfaceVariant)
            else if(shown.isNullOrEmpty()) Text("No transactions yet. Tap Receive to get your ${chain.title} address.",color=MaterialTheme.colorScheme.onSurfaceVariant)
            shown?.take(30)?.forEach { item -> TransactionRow(item,names,unit=chain.symbol) { selectedTx=item.txid } }
        } else Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            SectionHeader("Where your coins are",caption="Tap an address to name it or show its QR code",accent=chain.color)
            val funded=snapshot?.addresses?.filter { it.confirmed>0 }?.sortedByDescending { it.confirmed } ?: emptyList()
            // Empty: used before but now empty, plus receiving addresses handed out and not yet paid.
            val empty=remember(snapshot,labelsVersion) {
                val account=ChainAccountStore(context).read(chain)
                val used=snapshot?.addresses?.filter { it.confirmed==0L } ?: emptyList()
                val known=snapshot?.addresses?.map { it.address.text }?.toSet() ?: emptySet()
                val issued=if(account==null || snapshot==null) emptyList() else
                    (snapshot.nextReceive..ChainReceiveIndex.current(context,chain,snapshot.nextReceive)).map { ChainAddressRow(0,it,account.address(0,it),0) }.filter { it.address.text !in known }
                used+issued
            }
            if(funded.isEmpty()) Text("No ${chain.title} held yet.",color=MaterialTheme.colorScheme.onSurfaceVariant)
            @Composable fun AddressCard(row: ChainAddressRow) {
                Surface(onClick={ renaming=row },color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal=16.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(nameOf(row),fontWeight=FontWeight.Bold,fontSize=14.sp,modifier=Modifier.weight(1f),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text("${formatTwistShort(row.confirmed)} ${chain.symbol}",fontWeight=FontWeight.Bold,fontSize=14.sp)
                        }
                        Text(shortAddress(row.address.text.substringAfter(':')),fontFamily=FontFamily.Monospace,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
                    }
                }
            }
            funded.forEach { AddressCard(it) }
            if(empty.isNotEmpty()) NavButton(if(showEmpty) "Hide empty addresses" else "Show ${empty.size} empty ${if(empty.size==1) "address" else "addresses"}",TwistIcon.SEARCH,
                accent=MaterialTheme.colorScheme.onSurfaceVariant,arrow=false) { showEmpty=!showEmpty }
            if(showEmpty) empty.forEach { AddressCard(it) }
            NavButton("Sweep or import a private key (paper wallet)",TwistIcon.KEY,modifier=Modifier.fillMaxWidth(),onClick=onSweep)
        }
        renaming?.let { row ->
            var text by remember(row) { mutableStateOf(OwnedLabels.read(context,row.address.text) ?: "") }
            AlertDialog(onDismissRequest={ renaming=null },title={ Text(nameOf(row)) },text={
                Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(row.address.text,fontFamily=FontFamily.Monospace,fontSize=12.sp)
                    OutlinedTextField(text,{ text=it.take(32) },label={ Text("Name (for example, Savings)") },singleLine=true,modifier=Modifier.fillMaxWidth())
                    Text("Names stay on this phone. Addresses can't be deleted: they come from your recovery words and always belong to you. Empty ones are simply hidden.",
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },confirmButton={ Button(onClick={ OwnedLabels.write(context,row.address.text,text); labelsVersion++; renaming=null }) { Text("Save name") } },
            dismissButton={ OutlinedButton(onClick={ renaming=null; onShowAddress(row.address.text) }) { Text("Show QR & copy") } })
        }
        Text("Recovery path ${chain.accountPath} · the same 24 words restore this in other ${chain.title} wallets.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
    }
    selectedTx?.let { txid ->
        val snap=snapshot
        val context=androidx.compose.ui.platform.LocalContext.current
        val item=snap?.let { LocalSends.merge(context,chain.name,it.history) }?.firstOrNull { it.txid==txid }
        if(snap==null || item==null) selectedTx=null
        else ChainTransactionDialog(chain,item,snap.tip,snap.addresses.map { it.address.scriptHex }.toSet(),
            snap.addresses.associate { it.address.text to it.label }) { selectedTx=null }
    }
}

/**
 * Heading card on a coin's own page: the same shape as that coin's row on the Wallet home page (colour edge, icon,
 * name on the left, amount and value on the right), only larger, so the page clearly continues from the row you tapped.
 */
@Composable internal fun CoinHeaderCard(icon: @Composable ()->Unit, title: String, status: String?, amount: String?, unit: String, value: String?, accent: Color,
    note: String? = null, onAmountClick: (()->Unit)? = null, onDetails: (()->Unit)? = null) {
    Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(22.dp),modifier=Modifier.fillMaxWidth().testTag("coin-header")) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(accent.copy(alpha=0.85f)))
            Column(Modifier.padding(horizontal=18.dp,vertical=18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    icon()
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(title,fontWeight=FontWeight.ExtraBold,fontSize=19.sp,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        status?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    Column(horizontalAlignment=Alignment.End) {
                        val text=amount?.let { "$it $unit" } ?: "— $unit"
                        val click=onAmountClick?.let { Modifier.clickable(onClickLabel="Show exact balance",onClick=it) } ?: Modifier
                        Text(text,fontWeight=FontWeight.ExtraBold,fontSize=when { text.length>12 -> 15.sp; text.length>10 -> 17.sp; else -> 20.sp },maxLines=1,softWrap=false,modifier=click)
                        value?.let { Text(it,style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                note?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold) }
                onDetails?.let { open ->
                    Text("Balance details ›",style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier=Modifier.clickable(onClickLabel="Show balance details",onClick=open).testTag("balance-details"))
                }
            }
        }
    }
}

/**
 * Coin row on the Wallet home page, drawn as a raised physical button: a soft shadow underneath, a border in the coin's
 * colour and a light top-to-bottom sheen. Pressing it sinks the button (shadow shrinks, it moves down slightly and
 * darkens a touch), like pressing a real key.
 */
@Composable internal fun CoinRow(icon: @Composable ()->Unit, title: String, subtitle: String?, amount: String?, unit: String, value: String?, accent: Color? = null, pressedPreview: Boolean = false, onClick: ()->Unit) {
    val press=remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val held by press.collectIsPressedAsState()
    val pressed=held || pressedPreview
    // Up: the button sits on a 5dp coloured edge with a soft shadow. Pressed: it moves down 4dp onto that edge.
    val lift by androidx.compose.animation.core.animateDpAsState(if(pressed) 1.dp else 6.dp,label="lift")
    val sink by androidx.compose.animation.core.animateDpAsState(if(pressed) 4.dp else 0.dp,label="sink")
    val depth=5.dp-sink
    val edge=accent ?: MaterialTheme.colorScheme.outline
    val shape=RoundedCornerShape(18.dp)
    val base=MaterialTheme.colorScheme.surface
    val dark=MaterialTheme.colorScheme.background.luminance()<0.5f
    val sheen=androidx.compose.ui.graphics.Brush.verticalGradient(
        if(pressed) listOf(edge.copy(alpha=0.10f).compositeOver(base),edge.copy(alpha=0.16f).compositeOver(base))
        else listOf(Color.White.copy(alpha=if(dark) 0.06f else 0.9f).compositeOver(base),edge.copy(alpha=0.07f).compositeOver(base)))
    Box(Modifier.fillMaxWidth().padding(bottom=6.dp).offset(y=sink)
        .drawBehind {
            // Soft shadow under the button, drawn directly so it looks the same on every phone.
            drawIntoCanvas { canvas ->
                val paint=androidx.compose.ui.graphics.Paint().asFrameworkPaint().apply {
                    isAntiAlias=true; color=base.toArgb()
                    setShadowLayer(lift.toPx()*1.6f,0f,lift.toPx()*0.7f,(if(dark) Color.Black.copy(alpha=0.6f) else edge.copy(alpha=0.35f).compositeOver(Color(0xFF1B2433).copy(alpha=0.35f))).toArgb())
                }
                val r=18.dp.toPx()
                canvas.nativeCanvas.drawRoundRect(0f,depth.toPx(),size.width,size.height+depth.toPx(),r,r,paint)
            }
            // The button's solid edge, in a deeper shade of the coin's colour.
            drawRoundRect(androidx.compose.ui.graphics.lerp(edge,Color.Black,if(dark) 0.45f else 0.25f),
                topLeft=androidx.compose.ui.geometry.Offset(0f,depth.toPx()),size=size,cornerRadius=androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()))
        }
        .clip(shape).background(sheen)
        .border(androidx.compose.foundation.BorderStroke(if(pressed) 2.dp else 1.5.dp,edge.copy(alpha=if(pressed) 1f else 0.85f)),shape)
        .clickable(interactionSource=press,indication=null,role=androidx.compose.ui.semantics.Role.Button,onClick=onClick)
        .testTag("coin-row")) {
        Row(Modifier.padding(horizontal=16.dp,vertical=15.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            icon()
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(title,fontWeight=FontWeight.Bold,fontSize=15.sp,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                subtitle?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            // Amount and unit always shown in full; long amounts use a slightly smaller size instead of being cut off.
            Column(horizontalAlignment=Alignment.End) {
                val text=amount?.let { "$it $unit" } ?: "—"
                Text(text,fontWeight=FontWeight.Bold,fontSize=if(text.length>13) 13.sp else 15.sp,maxLines=1,softWrap=false)
                value?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            TwistIconView(TwistIcon.CHEVRON,edge,18.dp)
        }
    }
}

/**
 * Imported keys on this coin's page: each keeps its own balance and can be spent from directly (phone unlock), or
 * removed. Balances are public lookups; nothing here needs the key itself.
 */
@Composable private fun ImportedKeysSection(chain: Chain, prices: Prices?, refreshing: Boolean, onShowAddress: (String)->Unit, onSend: (ChainKeyEntry,Long?)->Unit,
    onTotal: (Long)->Unit = {}) {
    val context=androidx.compose.ui.platform.LocalContext.current
    var entries by remember(chain) { mutableStateOf(runCatching { ChainKeyVault(context).entries() }.getOrDefault(emptyList())) }
    val found=remember(chain) { mutableStateMapOf<String,SweepFound?>() }
    var open by remember { mutableStateOf<ChainKeyEntry?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf<String?>(null) }
    // Private-key backup: shown only after a phone unlock, on a screen that blocks screenshots (unless allowed).
    var backupFor by remember { mutableStateOf<ChainKeyEntry?>(null) }
    var backupWif by remember { mutableStateOf<String?>(null) }
    var backupError by remember { mutableStateOf<String?>(null) }
    val backupUnlock=androidx.activity.compose.rememberLauncherForActivityResult(WalletCredentialContract()) { r ->
        val entry=backupFor
        if(r.resultCode!=android.app.Activity.RESULT_OK || entry==null) { backupFor=null; return@rememberLauncherForActivityResult }
        try { ChainKeyVault(context).unlock(entry).use { key -> backupWif=key.toWif() } }
        catch(e: Exception) { backupError=if(e.message==ChainKeyVault.LOCK_CHANGED) ChainKeyVault.LOCK_CHANGED else "Could not unlock the key. Try again." }
    }
    fun requestBackup(entry: ChainKeyEntry) {
        val keyguard=context.getSystemService(android.content.Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        @Suppress("DEPRECATION") val intent=keyguard.createConfirmDeviceCredentialIntent("Unlock Braid Wallet","Unlock to show the private key backup") ?: return
        backupFor=entry; backupWif=null; backupError=null
        runCatching { walletExternalLaunch { backupUnlock.launch(intent) } }.onFailure { backupFor=null }
    }
    LaunchedEffect(chain,entries,refreshing) {
        if(refreshing) return@LaunchedEffect
        entries.forEach { entry -> found[entry.id]=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { ImportedChainSpend.balance(chain,entry) }.getOrNull() } }
        // Keep the coin's balance in step with what the imported keys hold right now.
        if(entries.all { found[it.id]!=null }) entries.sumOf { found[it.id]!!.confirmed }.let { total -> ImportedChainTotals.save(context,chain,total); onTotal(total) }
    }
    if(entries.isEmpty()) return
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        SectionHeader("Imported keys",accent=chain.color)
        entries.forEach { entry ->
            val f=found[entry.id]
            Surface(onClick={ open=entry; confirmRemove=false },color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal=16.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(entry.name,fontWeight=FontWeight.Bold,fontSize=14.sp)
                        Text(shortAddress(entry.receiveAddress(chain).substringAfter(':')),fontFamily=FontFamily.Monospace,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
                        f?.takeIf { it.unconfirmed!=0L }?.let { Text("${if(it.unconfirmed>0) "+" else "−"}${formatTwistShort(Math.abs(it.unconfirmed))} ${chain.symbol} not confirmed yet",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary) }
                    }
                    Column(horizontalAlignment=Alignment.End) {
                        Text(f?.let { "${formatTwistShort(it.confirmed)} ${chain.symbol}" } ?: if(found.containsKey(entry.id)) "Unavailable" else "…",fontWeight=FontWeight.Bold,fontSize=14.sp)
                        f?.let { PriceService.value(prices,chain,it.confirmed) }?.let { Text(PriceService.format(prices!!.currency,it),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
    open?.let { entry ->
        val f=found[entry.id]
        AlertDialog(onDismissRequest={ open=null },title={ Text(entry.name) },text={
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(f?.let { "${formatTwistShort(it.confirmed)} ${chain.symbol} spendable" } ?: if(found.containsKey(entry.id)) "Balance unavailable right now. Tap the update button at the top and try again." else "Balance loading…",fontWeight=FontWeight.Bold)
                Text("Imported key. Payments come straight from this key, and any change goes back to it. Your recovery words do not back it up: keep the paper wallet safe.",
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(confirmRemove) Text("Remove this key from the phone? Its coins stay on the key, but you will need the paper wallet to reach them again.",color=MaterialTheme.colorScheme.error)
                renameText?.let { t -> OutlinedTextField(t,{ renameText=it.take(40) },label={ Text("Name") },singleLine=true,modifier=Modifier.fillMaxWidth()) }
                // Actions stacked full width inside the dialog (a dialog's own button row overlapped them on narrow phones).
                val wide=Modifier.fillMaxWidth()
                Spacer(Modifier.height(4.dp))
                if(renameText!=null) {
                    Button(onClick={ runCatching { ChainKeyVault(context).rename(entry,renameText!!) }; entries=runCatching { ChainKeyVault(context).entries() }.getOrDefault(emptyList())
                        renameText=null; open=null },enabled=renameText!!.isNotBlank(),modifier=wide,shape=RoundedCornerShape(14.dp)) { Text("Save name",fontWeight=FontWeight.Bold) }
                    OutlinedButton(onClick={ renameText=null },modifier=wide,shape=RoundedCornerShape(14.dp)) { Text("Cancel") }
                } else if(!confirmRemove) {
                    Button(onClick={ open=null; onSend(entry,f?.confirmed) },modifier=wide,shape=RoundedCornerShape(14.dp)) { Text("Send from this key",fontWeight=FontWeight.Bold) }
                    OutlinedButton(onClick={ open=null; onShowAddress(entry.receiveAddress(chain)) },modifier=wide,shape=RoundedCornerShape(14.dp)) { Text("Show address") }
                    OutlinedButton(onClick={ renameText=entry.name },modifier=wide,shape=RoundedCornerShape(14.dp)) { Text("Rename") }
                    OutlinedButton(onClick={ open=null; requestBackup(entry) },modifier=wide,shape=RoundedCornerShape(14.dp)) { Text("Show private key (backup)") }
                    TextButton(onClick={ confirmRemove=true },modifier=wide) { Text("Remove key",color=MaterialTheme.colorScheme.error) }
                } else {
                    Button(onClick={ runCatching { ChainKeyVault(context).remove(entry) }; entries=runCatching { ChainKeyVault(context).entries() }.getOrDefault(emptyList()); open=null },
                        colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error),modifier=wide,shape=RoundedCornerShape(14.dp)) { Text("Remove from phone",fontWeight=FontWeight.Bold) }
                    OutlinedButton(onClick={ confirmRemove=false },modifier=wide,shape=RoundedCornerShape(14.dp)) { Text("Keep it") }
                }
            }
        },confirmButton={ TextButton(onClick={ open=null; renameText=null; confirmRemove=false }) { Text("Close") } })
    }
    if(backupFor!=null && (backupWif!=null || backupError!=null)) {
        val wif=backupWif
        androidx.compose.ui.window.Dialog(onDismissRequest={ backupFor=null; backupWif=null; backupError=null },
            properties=androidx.compose.ui.window.DialogProperties(securePolicy=ScreenCapture.policy)) {
            Surface(shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("Private key backup",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                    if(wif!=null) {
                        Text("Anyone with this key can spend its coins. Write it down and keep it somewhere safe; never share it.",color=MaterialTheme.colorScheme.error)
                        Surface(color=Color.White,shape=RoundedCornerShape(12.dp)) { Text(wif,fontFamily=FontFamily.Monospace,fontSize=14.sp,color=Color(0xFF12161C),modifier=Modifier.padding(12.dp)) }
                    } else Text(backupError ?: "",color=MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick={ backupFor=null; backupWif=null; backupError=null },modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp)) { Text("Hide and close",fontWeight=FontWeight.Bold) }
                }
            }
        }
    }
}

/** Shown above Activity while a payment from this phone has an unknown outcome (the network did not confirm receiving it). */
@Composable internal fun OutcomeUnknownNote() {
    Surface(color=MaterialTheme.colorScheme.errorContainer,shape=RoundedCornerShape(14.dp),modifier=Modifier.fillMaxWidth().padding(vertical=6.dp).testTag("outcome-unknown")) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("Payment outcome not known yet",fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onErrorContainer)
            Text("Don't send it again. This page checks by itself: the payment will show as sent if it went through. If it didn't, the coins stay in your wallet.",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}
