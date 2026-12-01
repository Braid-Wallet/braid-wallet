package org.twistcoin.wallet

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One line of a balance breakdown: label on the left, amount on the right, optional explanation underneath. */
@Composable private fun BreakdownLine(label: String, amount: String, note: String? = null, bold: Boolean = false) {
    Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(label,modifier=Modifier.weight(1f),fontWeight=if(bold) FontWeight.ExtraBold else FontWeight.SemiBold)
            Text(amount,fontWeight=if(bold) FontWeight.ExtraBold else FontWeight.SemiBold)
        }
        note?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable private fun BreakdownDialog(title: String, onClose: ()->Unit, content: @Composable ColumnScope.()->Unit) {
    AlertDialog(onDismissRequest=onClose,title={ Text(title) },text={
        Column(Modifier.testTag("balance-breakdown"),verticalArrangement=Arrangement.spacedBy(14.dp),content=content)
    },confirmButton={ OutlinedButton(onClick=onClose,shape=RoundedCornerShape(14.dp)) { Text("Close",fontWeight=FontWeight.Bold) } })
}

/** The parts of a Bitcoin / Bitcoin Cash balance, from the last update (no extra network work). */
internal data class ChainBreakdown(val spendable: Long, val arriving: Long, val sending: Long, val imported: Long) {
    val total: Long get() = spendable+imported
    companion object {
        fun of(snapshot: ChainSnapshot, imported: Long) = ChainBreakdown(snapshot.shown,maxOf(0L,snapshot.unconfirmed),maxOf(0L,-snapshot.unconfirmed),imported)
    }
}

@Composable internal fun ChainBalanceDialog(chain: Chain, snapshot: ChainSnapshot, imported: Long, prices: Prices?, onClose: ()->Unit) {
    val parts=ChainBreakdown.of(snapshot,imported)
    fun text(sats: Long)="${formatTwistShort(sats)} ${chain.symbol}"+(PriceService.value(prices,chain,sats)?.let { " · "+PriceService.format(prices!!.currency,it) } ?: "")
    BreakdownDialog("${chain.title} balance",onClose) {
        BreakdownLine("In your wallet",text(parts.spendable),"Confirmed and ready to send. Payments you've just sent are already taken off.")
        if(parts.arriving>0) BreakdownLine("Arriving",text(parts.arriving),"Not confirmed yet. Added to your balance, and spendable, once it is in a block.")
        if(parts.sending>0) BreakdownLine("Being sent",text(parts.sending),"Not confirmed yet. Already taken off your balance; any change comes back when it confirms.")
        if(parts.imported>0) BreakdownLine("On imported keys",text(parts.imported),"Spend these from the key itself (Send → choose the key).")
        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
        BreakdownLine("Total shown",text(parts.total),bold=true)
        Text("Updated ${DateText.dateTime(snapshot.at)}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * TwistCoin: checks every coin in the recovery-word wallet (the same check as Send) to show what can be sent now,
 * what is still maturing (mining rewards need 100 blocks), held for a payment being sent, and not yet confirmed.
 */
@Composable internal fun TwistBalanceDialog(shown: Long?, onClose: ()->Unit) {
    val context=LocalContext.current
    var overview by remember { mutableStateOf<AccountOverview?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val account=PublicAccountStore(context).read()
        if(account==null) { failed=true; return@LaunchedEffect }
        // Another update may be using the network for a moment: wait for it rather than failing.
        repeat(10) { attempt ->
            val result=withContext(Dispatchers.IO) { runCatching { loadPortfolio(context,account,emptyList()) } }
            result.onSuccess { overview=it; return@LaunchedEffect }
            if(result.exceptionOrNull()?.message?.contains("Another wallet network operation")!=true || attempt==9) { failed=true; return@LaunchedEffect }
            delay(2_000)
        }
    }
    fun text(wisps: Long)="${formatTwistShort(wisps)} TWIST"
    BreakdownDialog("TwistCoin balance",onClose) {
        val o=overview
        when {
            o!=null -> {
                BreakdownLine("Ready to send",text(o.available),"Confirmed coins you can spend now.")
                if(o.immature>0) BreakdownLine("Mining rewards maturing",text(o.immature),"New mining rewards can be spent once 100 blocks have been added after them.")
                if(o.reserved>0) BreakdownLine("Held for a payment",text(o.reserved),"Being used by a payment sent from this phone; released if that payment doesn't go through.")
                if(o.pending>0) BreakdownLine("Arriving",text(o.pending),"Not confirmed yet.")
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                BreakdownLine("Total confirmed",text(o.confirmed),bold=true)
            }
            failed -> {
                shown?.let { BreakdownLine("Balance",text(it),bold=true) }
                Text("Couldn't check the details just now. Try again in a moment.",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
            }
            else -> Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp); Text("Checking your coins…")
            }
        }
    }
}
