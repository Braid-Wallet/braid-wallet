package org.twistcoin.wallet

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Personal notes on transactions, kept only on this phone. */
internal object TxNotes {
    private fun prefs(context: Context)=context.getSharedPreferences("tx-notes",Context.MODE_PRIVATE)
    fun read(context: Context, txid: String): String = prefs(context).getString(txid,null) ?: ""
    fun write(context: Context, txid: String, note: String) {
        val clean=note.take(200)
        prefs(context).edit().apply { if(clean.isBlank()) remove(txid) else putString(txid,clean) }.apply()
    }
}

/** Everything the transaction screen shows, for any coin. Public data only. */
internal class TxView(
    val txid: String,
    val coin: Chain?,                 // null = TwistCoin
    val net: Long?,                   // change to the wallet/address, in the coin's smallest unit
    val coinbase: Boolean,
    val height: Long,
    val confirmations: Long,
    val tip: Long,
    val timestamp: Long?,
    val counterparty: String?,        // the other side (sent to) or the receiving address
    val counterpartyName: String?,
    val external: Boolean?,           // money left for someone else's address (BTC/BCH); null = TwistCoin rule
    val fee: Long?,
    val fiat: (Long)->String?,        // value in the user's money, null when there is no price
    val explorerUrl: String,
    val explorerName: String,
    val detailLines: List<String>,    // "More details" (outputs, size …)
    val loading: Boolean = false,
    val failed: Boolean = false,
    val onRetry: (()->Unit)? = null,
    val moved: Long? = null,          // move or merge within the wallet: amount that arrived at the wallet's own address
    val outcomeUnknown: Boolean = false, // sent from this phone; the network has not confirmed receiving it yet
) {
    val symbol get() = coin?.symbol ?: "TWIST"
    val kind: String get() = when {
        coinbase -> "Mining reward"
        net==null -> "Transaction"
        net>0 -> "Received"
        moved!=null -> "Moved"
        external==true -> "Sent"
        external==false -> "Moved"
        net> -10_000L && net<=0 -> "Moved"
        else -> "Sent"
    }
}

/** Address with its first and last characters in bold, so it is easy to check by eye. */
private fun emphasised(address: String): AnnotatedString {
    val text=address.substringAfter(':')
    if(text.length<=20) return AnnotatedString(text)
    return buildAnnotatedString {
        withStyle(SpanStyle(fontWeight=FontWeight.Bold)) { append(text.take(6)) }
        append(text.substring(6,14)); append("…"); append(text.substring(text.length-14,text.length-6))
        withStyle(SpanStyle(fontWeight=FontWeight.Bold)) { append(text.takeLast(6)) }
    }
}

/**
 * Full-screen transaction details, the same for TwistCoin, Bitcoin and Bitcoin Cash: direction, amount card,
 * then Status, To, Date, Value now, Personal memo, Fee, More details, and Share / View on explorer.
 */
@Composable internal fun TxDetailScreen(view: TxView, onClose: ()->Unit) {
    val context=LocalContext.current
    val uri=LocalUriHandler.current
    val clipboard=LocalClipboardManager.current
    val tint=coinColor(view.coin)
    var note by remember(view.txid) { mutableStateOf(TxNotes.read(context,view.txid)) }
    var more by remember(view.txid) { mutableStateOf(false) }
    var copied by remember(view.txid) { mutableStateOf(false) }
    val received=view.net?.let { it>0 } ?: view.coinbase
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        BackHandler { onClose() }
        Surface(Modifier.fillMaxSize().testTag("tx-detail"),color=MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                // Header stays put while the details scroll, so Back is always in reach.
                Box(Modifier.fillMaxWidth().padding(start=20.dp,end=20.dp,top=12.dp,bottom=4.dp)) {
                    IconButton(onClick=onClose,modifier=Modifier.align(Alignment.CenterStart).semantics { contentDescription="Back" }) { TwistIconView(TwistIcon.BACK,MaterialTheme.colorScheme.onSurface) }
                    Row(Modifier.align(Alignment.Center),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Surface(color=tint,shape=CircleShape,modifier=Modifier.size(26.dp)) {
                            Box(contentAlignment=Alignment.Center) { TwistIconView(if(view.coinbase) TwistIcon.COINS else if(received) TwistIcon.RECEIVE else TwistIcon.SEND,Color.White,15.dp) }
                        }
                        Text(view.kind.uppercase(),fontSize=22.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=0.5.sp)
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Surface(color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(24.dp),border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                            if(view.coin==null) TwistLogo(56.dp) else CoinIcon(view.coin,56.dp)
                            val coinText=view.moved?.let { formatTwistShort(it)+" "+view.symbol }
                                ?: view.net?.let { (if(it>0) "+" else if(it<0) "−" else "")+formatTwistShort(Math.abs(it))+" "+view.symbol }
                            val money=(view.moved ?: view.net)?.let { view.fiat(Math.abs(it)) }
                            Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
                                Text(money?.let { if(view.moved!=null) it else (if(received) "+" else "−")+it } ?: coinText ?: view.kind,fontSize=if((money ?: coinText ?: "").length>14) 26.sp else 32.sp,fontWeight=FontWeight.ExtraBold,maxLines=1)
                                if(money!=null && coinText!=null) Text(coinText,fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        val dash=MaterialTheme.colorScheme.outlineVariant
                        Canvas(Modifier.fillMaxWidth().height(1.dp)) { drawLine(dash,Offset(0f,0f),Offset(size.width,0f),2f,pathEffect=PathEffect.dashPathEffect(floatArrayOf(10f,10f))) }
                        DetailRow("Status") {
                            val confirmed=view.height>0
                            Surface(color=(if(confirmed) tint else MaterialTheme.colorScheme.error).copy(alpha=0.14f),shape=RoundedCornerShape(50)) {
                                Text(if(confirmed) "Confirmed" else if(view.outcomeUnknown) "Outcome not known yet" else "Not confirmed yet",modifier=Modifier.padding(horizontal=14.dp,vertical=6.dp),
                                    color=if(confirmed) tint else MaterialTheme.colorScheme.error,fontWeight=FontWeight.SemiBold)
                            }
                        }
                        if(view.outcomeUnknown && view.height<=0) Text("The network has not confirmed receiving this payment yet. Don't send it again: if it went through it will show as sent here, and if not, the coins stay in your wallet.",
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
                        if(view.height>0) Text("${view.confirmations} confirmation${if(view.confirmations==1L) "" else "s"} · block ${view.height}",
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        view.counterparty?.let { address ->
                            LabelBlock(if(view.kind=="Sent") "To" else "In") {
                                view.counterpartyName?.let { Text(it,fontWeight=FontWeight.SemiBold) }
                                // Copy puts the full address on the clipboard, ready to paste into Send to pay it again.
                                var addressCopied by remember(address) { mutableStateOf(false) }
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Text(emphasised(address),fontSize=15.sp,modifier=Modifier.weight(1f))
                                    IconButton(onClick={ clipboard.setText(AnnotatedString(address)); addressCopied=true },
                                        modifier=Modifier.semantics { contentDescription="Copy address" }) {
                                        TwistIconView(TwistIcon.COPY,if(addressCopied) tint else MaterialTheme.colorScheme.onSurfaceVariant,20.dp)
                                    }
                                }
                                if(addressCopied) Text("Address copied",style=MaterialTheme.typography.bodySmall,color=tint,fontWeight=FontWeight.Bold)
                            }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        }
                        view.timestamp?.let { t ->
                            LabelBlock("Date") { Text(DateText.dateTime(t*1000)) }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        }
                        (view.moved ?: view.net)?.let { view.fiat(Math.abs(it)) }?.let { now ->
                            LabelBlock("Value now") { Text(now) }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        }
                        LabelBlock("Personal memo") {
                            TextField(note,{ note=it.take(200); TxNotes.write(context,view.txid,note) },placeholder={ Text("Enter a personal note for this transaction") },
                                modifier=Modifier.fillMaxWidth(),colors=TextFieldDefaults.colors(focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent))
                        }
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        if(view.moved!=null) {
                            LabelBlock("What happened") { Text("Moved within your wallet. Nothing left the wallet except the network fee.") }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        }
                        if(!view.coinbase) (view.fee ?: view.moved?.let { _ -> view.net?.takeIf { it<0 }?.let { -it } })?.let { fee ->
                            LabelBlock("Fee") { Text("${formatTwistShort(fee)} ${view.symbol}"+(view.fiat(fee)?.let { " ($it)" } ?: "")) }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        }
                        Row(Modifier.fillMaxWidth().clickable { more=!more },verticalAlignment=Alignment.CenterVertically) {
                            Text("More details",fontWeight=FontWeight.Bold,fontSize=16.sp,modifier=Modifier.weight(1f))
                            Text(if(more) "Hide" else "Show",color=tint,fontWeight=FontWeight.SemiBold)
                        }
                        if(more) Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            when {
                                view.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                                view.failed -> view.onRetry?.let { retry -> TextButton(onClick=retry) { Text("Details could not be loaded. Retry") } }
                            }
                            view.detailLines.forEach { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                            Text("Transaction ID",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            SelectionContainer { Text(view.txid,style=MaterialTheme.typography.bodySmall) }
                            TextButton(onClick={ clipboard.setText(AnnotatedString(view.txid)); copied=true },contentPadding=PaddingValues(0.dp)) {
                                Text(if(copied) "Transaction ID copied" else "Copy transaction ID",color=tint) }
                        }
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        Text("Share transaction",color=tint,fontWeight=FontWeight.Bold,fontSize=17.sp,modifier=Modifier.fillMaxWidth().clickable {
                            val text="${view.kind} ${view.net?.let { formatTwistShort(Math.abs(it))+" "+view.symbol } ?: ""}\n${view.explorerUrl}"
                            runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text),"Share transaction")) }
                        }.padding(vertical=6.dp))
                        Text("View transaction on ${view.explorerName}",color=tint,fontWeight=FontWeight.Bold,fontSize=17.sp,
                            modifier=Modifier.fillMaxWidth().clickable { runCatching { uri.openUri(view.explorerUrl) } }.padding(vertical=6.dp))
                    }
                }
                // Room below the last link so it can be scrolled clear of the phone's navigation bar and tapped.
                Spacer(Modifier.navigationBarsPadding().height(96.dp))
                }
            }
        }
    }
}

@Composable private fun DetailRow(label: String, value: @Composable ()->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(label,fontWeight=FontWeight.Bold,fontSize=16.sp,modifier=Modifier.weight(1f)); value()
    }
}
@Composable private fun LabelBlock(label: String, content: @Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(label,fontWeight=FontWeight.Bold,fontSize=16.sp); content()
    }
}

/** Bitcoin / Bitcoin Cash: builds the screen from a history row, loading fee and size from the server. */
@Composable internal fun ChainTxScreen(chain: Chain, item: HistoryItem, tip: Long, ownScripts: Set<String>, names: Map<String,String>, prices: Prices?, onClose: ()->Unit) {
    var info by remember(item.txid) { mutableStateOf<ChainTxInfo?>(null) }
    var failed by remember(item.txid) { mutableStateOf(false) }
    var attempt by remember(item.txid) { mutableStateOf(0) }
    LaunchedEffect(item.txid,attempt) {
        failed=false
        info=runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ChainTxDetails.load(chain,item.txid,ownScripts) } }.getOrNull()
        failed=info==null
    }
    val external=item.external ?: if(item.netWisps!=null && item.netWisps<0 && item.coinbase!=true) item.toAddress!=null && item.toAddress !in names else null
    val loaded=info
    TxDetailScreen(TxView(item.txid,chain,item.netWisps,item.coinbase==true,item.height,item.confirmations,tip,item.timestamp,
        item.toAddress,item.toAddress?.let { names[it] ?: recipientName(LocalContext.current,it) },external,loaded?.fee,
        { sats -> PriceService.value(prices,chain,sats)?.let { PriceService.format(prices!!.currency,it) } },
        ChainTxDetails.explorerLink(chain,item.txid),ChainTxDetails.explorerName(chain),
        loaded?.let { listOf("Outputs to your wallet: ${formatTwistShort(it.toWallet)} ${chain.symbol}","${it.walletOutputs} to your wallet · ${it.outputs} outputs in total",
            "${it.size} ${if(chain==Chain.BTC) "virtual bytes" else "bytes"}") } ?: emptyList(),
        loading=loaded==null && !failed,failed=failed,onRetry={ attempt++ },moved=item.moved,outcomeUnknown=item.outcomeUnknown),onClose)
}
