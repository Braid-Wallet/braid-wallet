package org.twistcoin.wallet

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

@Composable
fun TransactionDetailsDialog(item: HistoryItem, wallet: WalletSnapshot, saved: Boolean, state: TransactionState, onRetry: () -> Unit, onClose: () -> Unit, portfolio: Boolean = false) {
    // Same full-screen layout as Bitcoin / Bitcoin Cash. TwistCoin has no market price, so amounts stay in TWIST.
    val context = androidx.compose.ui.platform.LocalContext.current
    val details = state.details
    val lines = details?.let { listOf(
        (if (portfolio) "Outputs to your wallet" else "Outputs to this address") + ": ${formatTwistShort(it.receivedWisps)} TWIST",
        "${it.matchingOutputs} matching outputs · ${it.totalOutputs} outputs in total",
        "${it.virtualBytes} virtual bytes") } ?: emptyList()
    TxDetailScreen(TxView(item.txid, null, item.netWisps, item.coinbase == true || details?.coinbase == true, item.height, item.confirmations, wallet.tip,
        item.timestamp, item.toAddress, item.toAddress?.let { recipientName(context, it) }, null, null, { null },
        "${ExplorerRepository.ORIGIN}/tx/${item.txid}", "the TwistCoin explorer", lines,
        loading = state.loading, failed = state.error != null, onRetry = onRetry, moved = item.moved, outcomeUnknown = item.outcomeUnknown), onClose)
}
