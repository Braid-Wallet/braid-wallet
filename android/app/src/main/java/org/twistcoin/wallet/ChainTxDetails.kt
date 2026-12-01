package org.twistcoin.wallet

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.json.JSONArray

/** Facts about one Bitcoin / Bitcoin Cash transaction, read from the raw transaction (txid checked). Display only. */
internal data class ChainTxInfo(val toWallet: Long, val walletOutputs: Int, val outputs: Int, val size: Long, val fee: Long?, val coinbase: Boolean)

internal object ChainTxDetails {
    /** Fee is worked out only when the transaction has at most 25 inputs (each needs its previous transaction). */
    fun load(chain: Chain, txid: String, ownScripts: Set<String>): ChainTxInfo = ChainNetwork.read(chain) { call -> describe(chain,txid,ownScripts,call) }
    fun describe(chain: Chain, txid: String, ownScripts: Set<String>, call: (String,JSONArray)->Any): ChainTxInfo {
        require(txid.matches(Regex("[0-9a-f]{64}")))
        fun tx(id: String): Transaction = Transaction(MainNetParams.get(),ChainNetwork.hexBytes(call("blockchain.transaction.get",JSONArray().put(id).put(false)) as String))
            .also { require(it.txId.toString()==id) { "Transaction ID mismatch" } }
        val transaction=tx(txid)
        val mine=transaction.outputs.filter { out -> out.scriptBytes.joinToString("") { "%02x".format(it.toInt() and 255) } in ownScripts }
        val size=if(chain==Chain.BTC) transaction.vsize.toLong() else transaction.bitcoinSerialize().size.toLong()
        val fee=when {
            transaction.isCoinBase -> 0L
            transaction.inputs.size>25 -> null
            else -> runCatching {
                val inputs=transaction.inputs.fold(0L) { sum,input -> Math.addExact(sum,tx(input.outpoint.hash.toString()).getOutput(input.outpoint.index).value.value) }
                (inputs-transaction.outputSum.value).takeIf { it>=0 }
            }.getOrNull()
        }
        return ChainTxInfo(mine.fold(0L) { s,o -> s+o.value.value },mine.size,transaction.outputs.size,size,fee,transaction.isCoinBase)
    }
    fun explorerLink(chain: Chain, txid: String) = when(chain) {
        Chain.BTC -> "https://mempool.space/tx/$txid"
        Chain.BCH -> "https://blockchair.com/bitcoin-cash/transaction/$txid"
    }
    fun explorerName(chain: Chain) = when(chain) { Chain.BTC -> "mempool.space"; Chain.BCH -> "Blockchair" }
}

/** Bitcoin / Bitcoin Cash transaction details: the shared full-screen layout (see TxDetailScreen). */
@Composable internal fun ChainTransactionDialog(chain: Chain, item: HistoryItem, tip: Long, ownScripts: Set<String>, names: Map<String,String> = emptyMap(), onClose: ()->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current
    val prices=remember { PriceService.cached(context,FiatPreference.read(context)) }
    ChainTxScreen(chain,item,tip,ownScripts,names,prices,onClose)
}
