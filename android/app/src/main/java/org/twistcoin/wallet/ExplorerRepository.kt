package org.twistcoin.wallet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.coroutineContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.math.BigDecimal
import java.io.ByteArrayOutputStream

data class HistoryItem(val txid: String, val height: Long, val coinbase: Boolean?, val confirmations: Long, val netWisps: Long? = null, val timestamp: Long? = null, val toAddress: String? = null,
    /** true when part of the payment went to an address outside this wallet; false for a move or merge within it; null = not known. */
    val external: Boolean? = null,
    /** For a move or merge within the wallet: the amount that arrived at the wallet's own address (the fee is -netWisps). */
    val moved: Long? = null,
    /** Sent from this phone but the network has not confirmed receiving it: never send it again; it updates by itself. */
    val outcomeUnknown: Boolean = false)
data class WalletSnapshot(val address: TwistAddress, val confirmedWisps: Long, val pendingWisps: Long?, val history: List<HistoryItem>, val txCount: Long, val tip: Long, val refreshedAt: Long, val offset: Int)
fun formatTwist(wisps: Long): String = BigDecimal.valueOf(wisps, 8).toPlainString()

class ExplorerRepository(private val fetch: (String) -> JSONObject = ::fetchJson) {
    internal suspend fun loadPortfolioTransaction(txid: String,addresses: List<TwistAddress>): TransactionDetails = withContext(Dispatchers.IO) {
        require(txid.matches(Regex("[0-9a-f]{64}")) && addresses.isNotEmpty())
        require(fetch("/api/block/0").getString("hash")==GENESIS)
        val json=fetch("/api/tx/$txid")
        val parts=addresses.distinctBy { it.scriptHex }.map { parseTransactionDetails(json,txid,it) }
        parts.first().copy(receivedWisps=parts.fold(0L) { sum,part -> Math.addExact(sum,part.receivedWisps) },matchingOutputs=parts.sumOf { it.matchingOutputs })
    }
    suspend fun loadTransaction(txid: String, address: TwistAddress): TransactionDetails = withContext(Dispatchers.IO) {
        require(txid.matches(Regex("[0-9a-f]{64}")))
        require(fetch("/api/block/0").getString("hash") == GENESIS) { "The server is on a different network." }
        parseTransactionDetails(fetch("/api/tx/$txid"), txid, address)
    }
    /** Balance and history ids only: one request per address, for a wallet total. Genesis and tip are checked once by the caller. */
    internal suspend fun loadBalance(address: TwistAddress, tip: Long): WalletSnapshot = withContext(Dispatchers.IO) {
        parseSnapshot(address,fetch("/api/address/${address.text}?limit=10&offset=0&sort=desc"),tip,0)
    }
    internal suspend fun checkedTip(): Long = withContext(Dispatchers.IO) {
        require(fetch("/api/block/0").getString("hash") == GENESIS) { "The server is on a different network." }
        exactLong(fetch("/api/blocks/tip"),"height")
    }
    suspend fun load(address: TwistAddress, offset: Int = 0): WalletSnapshot = withContext(Dispatchers.IO) {
        require(offset >= 0)
        val genesis = fetch("/api/block/0")
        require(genesis.getString("hash") == GENESIS) { "The server is on a different network." }
        val tip = exactLong(fetch("/api/blocks/tip"),"height")
        val response = fetch("/api/address/${address.text}?limit=10&offset=$offset&sort=desc")
        // Validate the address and index before requesting any transaction details.
        val snapshot = parseSnapshot(address,response,tip,offset)
        val slots = Semaphore(3)
        val detailed = coroutineScope {
            snapshot.history.map { item -> async {
                slots.withPermit {
                    coroutineContext.ensureActive()
                    try {
                        val json=fetch("/api/tx/${item.txid}")
                        require(json.getString("txid")==item.txid)
                        val classified=item.copy(coinbase=json.getJSONArray("vin").getJSONObject(0).has("coinbase"))
                        runCatching { transactionSummary(classified,json,address) }.getOrDefault(classified)
                    }
                    catch(cancelled: CancellationException) { throw cancelled }
                    catch(error: Exception) { item }
                }
            } }.awaitAll()
        }
        snapshot.copy(history = detailed)
    }
    companion object {
        const val ORIGIN = "https://explorer.twistcoin.org"
        const val GENESIS = "0000000000010248a159720bbe1efa86184e3df2b244a3987d3a7f4632dc2069"
        fun parseSnapshot(address: TwistAddress, response: JSONObject, tip: Long, offset: Int, fetch: ((String) -> JSONObject)? = null): WalletSnapshot {
            require(offset >= 0)
            require(response.optBoolean("success",true)) { "The explorer could not read this address. Its legacy-address support may be limited." }
            val validation = response.getJSONObject("validateaddress")
            require(validation.getBoolean("isvalid") && validation.getString("scriptPubKey") == address.scriptHex) { "The server returned a different address script." }
            require(response.getString("electrumScripthash") == address.electrumHash) { "The server returned an incorrect script hash." }
            val history = response.getJSONObject("txHistory")
            require((if (history.has("errors")) history.getJSONArray("errors").length() else null ?: 0) == 0) { "The address index is unavailable. Try again later." }
            val count = exactLong(history,"txCount")
            require(count >= 0 && tip >= 0)
            val ids = history.getJSONArray("txids")
            require(ids.length() <= 10 && ids.length() <= count && (ids.length() == 0 || offset.toLong() + ids.length() <= count)) { "The explorer returned an invalid history page." }
            require((0 until ids.length()).map { ids.getString(it) }.toSet().size == ids.length()) { "The explorer returned duplicate transactions. Try again later." }
            val heights = history.getJSONObject("blockHeightsByTxid")
            val items = (0 until ids.length()).map { index ->
                val id = ids.getString(index)
                require(id.matches(Regex("[0-9a-f]{64}"))) { "Invalid transaction identifier from server." }
                val height = exactLong(heights,id)
                require(height <= tip) { "The explorer returned a transaction beyond the reported chain tip." }
                val confirmations = if (height > 0) (tip - height + 1).coerceAtLeast(0) else 0
                // A detail lookup failure must not discard successfully received balance/history.
                val coinbase = fetch?.let { lookupCoinbase(id, it) }
                HistoryItem(id,height,coinbase,confirmations)
            }.distinctBy { it.txid }
            val balance = exactLong(history,"balanceSat")
            require(balance >= 0) { "Invalid confirmed balance from server." }
            return WalletSnapshot(address,balance,if (history.has("unconfirmedBalanceSat")) exactLong(history,"unconfirmedBalanceSat") else null,items,count,tip,System.currentTimeMillis(),offset)
        }
        private fun lookupCoinbase(id: String, fetch: (String) -> JSONObject): Boolean? = try {
            val transaction = fetch("/api/tx/$id")
            require(transaction.getString("txid") == id)
            transaction.getJSONArray("vin").getJSONObject(0).has("coinbase")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        fun fetchJson(path: String): JSONObject {
            return readConnection(URL(ORIGIN + path).openConnection() as HttpURLConnection)
        }
        internal fun readConnection(connection: HttpURLConnection): JSONObject {
            try {
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("User-Agent", "TwistWallet-watchonly/0.1")
                require(connection.responseCode == 200) { "Explorer unavailable (HTTP ${connection.responseCode})." }
                val bytes = connection.inputStream.use { stream ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= 2_000_000) { "Explorer response was too large." }
                        output.write(buffer,0,count)
                    }
                    output.toByteArray()
                }
                return JSONObject(String(bytes,Charsets.UTF_8))
            } finally { connection.disconnect() }
        }
    }
}




