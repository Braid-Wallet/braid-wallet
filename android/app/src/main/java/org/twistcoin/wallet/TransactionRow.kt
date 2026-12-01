package org.twistcoin.wallet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date
import org.json.JSONObject

/** Display-only explorer information. Incomplete input ownership never becomes an invented net amount. */
internal fun transactionSummary(item: HistoryItem,json: JSONObject,address: TwistAddress): HistoryItem = transactionSummary(item,json,listOf(address))
internal fun transactionSummary(item: HistoryItem,json: JSONObject,addresses: List<TwistAddress>): HistoryItem {
    require(addresses.isNotEmpty())
    val scripts=addresses.map { it.scriptHex }.toSet()
    val details=parseTransactionDetails(json,item.txid,addresses.first())
    var net: Long?=0L
    // Largest output to this wallet, and largest output elsewhere: used only to name the other side in plain words.
    var ownTo: Pair<String,Long>?=null; var otherTo: Pair<String,Long>?=null; var ownTotal=0L; var paidOut=false
    val outputs=json.getJSONArray("vout")
    for(index in 0 until outputs.length()) {
        val output=outputs.getJSONObject(index)
        val script=output.getJSONObject("scriptPubKey")
        val value=BigDecimal(output.get("value").toString()).movePointRight(8).longValueExact()
        val shown=script.optString("address").takeIf { it.isNotBlank() && runCatching { TwistAddress.parse(it).scriptHex==script.getString("hex").lowercase() }.getOrDefault(false) }
        if(script.getString("hex").lowercase() in scripts) {
            net=Math.addExact(net!!,value); ownTotal=Math.addExact(ownTotal,value)
            if(shown!=null && (ownTo==null || value>ownTo.second)) ownTo=shown to value
        } else {
            if(value>0) paidOut=true
            if(shown!=null && (otherTo==null || value>otherTo.second)) otherTo=shown to value
        }
    }
    if(!details.coinbase) {
        val inputs=json.getJSONArray("vin")
        for(index in 0 until inputs.length()) {
            val input=inputs.getJSONObject(index)
            val owner=input.optJSONObject("scriptSig")?.optString("address")
            if(owner.isNullOrBlank() || !input.has("value")) { net=null; break }
            val value=BigDecimal(input.get("value").toString()).movePointRight(8).longValueExact()
            require(value in 0..MAX_WISPS)
            val parsed=runCatching { TwistAddress.parse(owner) }.getOrNull()
            if(parsed==null) { net=null; break }
            if(parsed.scriptHex in scripts) net=Math.subtractExact(net!!,value)
        }
    }
    require(net==null || net in -MAX_WISPS..MAX_WISPS)
    val time=if(json.has("blocktime")) exactLong(json,"blocktime") else if(json.has("time")) exactLong(json,"time") else null
    require(time==null || time in 0..253402300799L)
    // A send means part of it went to an address outside the wallet; otherwise it was a move or merge within the wallet.
    val outside=otherTo!=null || paidOut
    val sent=net!=null && net<0L && outside && !details.coinbase
    return item.copy(coinbase=details.coinbase,netWisps=net,timestamp=time,toAddress=if(net==null) null else if(sent) otherTo?.first else ownTo?.first,
        external=if(net==null || details.coinbase) null else outside,
        moved=if(net!=null && net<=0L && !outside && !details.coinbase) ownTotal else null)
}

/** Plain-English title for a history row, e.g. "Sent to Savings" or "Mining reward to Rig B". */
/**
 * external: for Bitcoin / Bitcoin Cash rows, whether money left the wallet (a payment went to someone else's address).
 * null = TwistCoin rule (a small net loss means a move within the wallet that only paid the fee).
 */
internal fun transactionTitle(item: HistoryItem,name: String?,external: Boolean?=null): String {
    val received=item.netWisps?.let { it>0 } ?: (item.coinbase==true)
    val internal=item.netWisps!=null && item.netWisps<=0L && item.coinbase!=true && (external?.not() ?: (item.netWisps> -10_000L))
    val base=if(item.coinbase==true) "Mining reward" else if(item.netWisps==null) "Transaction" else if(received) "Received" else if(internal) "Moved within wallet" else "Sent"
    if(name==null || item.netWisps==null && item.coinbase!=true) return base
    return when(base) { "Mining reward" -> "Mining reward to $name"; "Received" -> "Received in $name"; "Moved within wallet" -> "Moved to $name"; "Sent" -> "Sent to $name"; else -> base }
}

/** coin: when set (lists mixing coins), the icon bubble is tinted in that coin's colour so each coin is easy to spot. */
@Composable internal fun TransactionRow(item: HistoryItem,names: Map<String,String> = emptyMap(),self: String? = null,unit: String? = null,coin: androidx.compose.ui.graphics.Color? = null,onClick: ()->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current
    val received=item.netWisps?.let { it>0 } ?: (item.coinbase==true)
    // Name the other side only when it adds something: never the address being viewed, and a raw address only for payments out.
    // Bitcoin / Bitcoin Cash: any payment to an address outside the wallet is a send, however small.
    val external=item.external ?: if(unit!=null && unit!="TWIST" && item.netWisps!=null && item.netWisps<0 && item.coinbase!=true) item.toAddress!=null && item.toAddress !in names else null
    val sentOut=external ?: (item.netWisps!=null && item.netWisps< -10_000L && item.coinbase!=true)
    val name=androidx.compose.runtime.remember(item.toAddress,names,self) { item.toAddress?.takeIf { it!=self }?.let { address -> names[address] ?: recipientName(context,address) ?: if(sentOut) shortAddress(address.substringAfter(':')) else null } }
    // Details not readable: still say which coin it is, rather than a bare "Transaction".
    val title=if(item.netWisps==null && item.coinbase!=true && unit!=null && unit!="TWIST") "$unit transaction" else transactionTitle(item,name,external)
    val accent=if(received) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface
    val icon=if(item.coinbase==true) TwistIcon.COINS else if(received) TwistIcon.RECEIVE else if(item.netWisps==null) TwistIcon.ACTIVITY else TwistIcon.SEND
    Surface(onClick=onClick,color=MaterialTheme.colorScheme.surface,modifier=Modifier.fillMaxWidth().testTag("transaction-row")) {
        Row(Modifier.padding(vertical=14.dp,horizontal=2.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Surface(shape=androidx.compose.foundation.shape.CircleShape,color=coin?.copy(alpha=0.16f) ?: if(received) MaterialTheme.colorScheme.secondary.copy(alpha=0.12f) else MaterialTheme.colorScheme.surfaceVariant,modifier=Modifier.size(42.dp)) {
                Box(contentAlignment=Alignment.Center) { TwistIconView(icon,coin ?: accent,20.dp) }
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(title,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val stamp=item.timestamp?.let { DateText.dateTime(it*1000) }
                // A move or merge: the amount is what arrived at the wallet's own address; the fee is shown on its own.
                val feeNote=item.moved?.let { _ -> item.netWisps?.takeIf { it<0 }?.let { " · fee "+formatTwistShort(-it) } } ?: ""
                if(item.outcomeUnknown) Text("Outcome not known yet · don't send it again",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                else if(item.height<=0) Text("Not confirmed yet"+(stamp?.let { " · $it" } ?: "")+feeNote,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                else Text((stamp ?: "Confirmed")+feeNote,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item.moved?.let { Text(formatTwistShort(it)+(unit?.let { u -> " $u" } ?: ""),style=MaterialTheme.typography.titleMedium,color=accent,maxLines=1) }
            ?: item.netWisps?.let { Text((if(it>0) "+" else if(it<0) "−" else "")+formatTwistShort(Math.abs(it))+(unit?.let { u -> " $u" } ?: ""),style=MaterialTheme.typography.titleMedium,color=accent,maxLines=1) }
            TwistIconView(TwistIcon.CHEVRON,MaterialTheme.colorScheme.onSurfaceVariant,16.dp)
        }
    }
    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
}

@Composable internal fun QrScanIcon() {
    val color=MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(20.dp)) {
        val edge=size.width; val segment=edge*.28f
        listOf(Offset(0f,0f),Offset(edge,0f),Offset(0f,edge),Offset(edge,edge)).forEach { corner ->
            val dx=if(corner.x==0f) segment else -segment; val dy=if(corner.y==0f) segment else -segment
            drawLine(color,corner,corner+Offset(dx,0f),2.dp.toPx()); drawLine(color,corner,corner+Offset(0f,dy),2.dp.toPx())
        }
        drawLine(color,Offset(edge*.2f,edge*.5f),Offset(edge*.8f,edge*.5f),2.dp.toPx())
    }
}

/** Dates as day, month, year everywhere in the app, e.g. "6 Oct 2026, 3:58 pm"; times as "3:58 pm". */
internal object DateText {
    private fun format(pattern: String, millis: Long)=java.text.SimpleDateFormat(pattern,java.util.Locale.UK).format(java.util.Date(millis))
    fun dateTime(millis: Long)=format("d MMM yyyy, h:mm a",millis)
    fun time(millis: Long)=format("h:mm a",millis)
}
