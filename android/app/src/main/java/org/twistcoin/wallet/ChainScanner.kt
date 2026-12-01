package org.twistcoin.wallet

import android.content.Context
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.json.JSONArray
import org.json.JSONObject

/** One used address of an extra chain and its confirmed balance. */
internal data class ChainAddressRow(val branch: Int, val index: Int, val address: TwistAddress, val confirmed: Long) {
    val label: String get() = if(branch==0) "Address ${index+1}" else "Change ${index+1}"
}

/** Display data for one extra chain. Server-reported index data; never used for signing decisions on its own. */
internal data class ChainSnapshot(val chain: Chain, val confirmed: Long, val unconfirmed: Long, val history: List<HistoryItem>,
    val addresses: List<ChainAddressRow>, val nextReceive: Int, val nextChange: Int, val tip: Long, val at: Long) {
    /** Balance to show: money already sent is taken off straight away; money still arriving is added once confirmed. */
    val shown: Long get() = confirmed+minOf(0L,unconfirmed)
    /** One line about payments not yet in a block, or null. */
    val pendingText: String? get() = when {
        unconfirmed>0 -> "+${formatTwistShort(unconfirmed)} ${chain.symbol} arriving, not confirmed yet"
        unconfirmed<0 -> "${formatTwistShort(-unconfirmed)} ${chain.symbol} being sent, not confirmed yet"
        else -> null }
}

/** TLS connection to one of the chain's servers, after proving the server is on that chain. Fails over to the next server. */
internal object ChainNetwork {
    fun <T> withServer(chain: Chain, connect: (FulcrumEndpoint)->FulcrumConnection = FulcrumConnection::connect,
                       own: ChainServer? = ChainServerSettings.current(chain), operation: ((String,JSONArray)->Any)->T): T {
        // Fail over to another server only while connecting and proving the chain. Once the operation starts, its
        // outcome (including errors) is final: a payment must never be silently re-run on a second server.
        var last: Exception?=null
        // Your own server first. Public servers are used only if you allowed them as a backup.
        if(own!=null && !ChainServers.recentlyFailed(own)) {
            val connection=try { ChainServers.connect(own) } catch(error: Exception) { last=error; null }
            if(connection!=null) {
                val call=ServerCall(connection)
                val proven=try { verifyChain(chain,call); true } catch(error: Exception) { last=error; runCatching { connection.close() }; false }
                if(proven) { ChainServers.markWorking(own); try { return operation(call) } finally { runCatching { connection.close() } } }
            }
            ChainServers.markFailed(own)
        }
        if(own!=null) {
            if(!own.fallback) throw IllegalStateException("Your ${chain.title} server could not be reached. Check it is running, or allow public servers as a backup in Settings.",last)
        }
        for(endpoint in chain.servers.shuffled()) {
            val connection=try { connect(endpoint) } catch(error: Exception) { last=error; continue }
            val call=ServerCall(connection)
            try { verifyChain(chain,call) } catch(error: Exception) { last=error; runCatching { connection.close() }; continue }
            try { return operation(call) } finally { runCatching { connection.close() } }
        }
        throw IllegalStateException("No ${chain.title} server could be reached. Try again later.",last)
    }
    /**
     * For read-only work only (balances, history, fees, planning): if a server drops part-way, the whole job starts again
     * on another server, up to 3 tries. Never used for broadcasting a payment.
     */
    fun <T> read(chain: Chain, operation: ((String,JSONArray)->Any)->T): T {
        var last: Exception?=null
        repeat(3) {
            try { return withServer(chain,operation=operation) }
            catch(error: Exception) {
                last=error
                // Nothing reachable at all: trying again straight away would only make the user wait longer.
                if(error.message?.startsWith("No ${chain.title} server could be reached")==true || error.message?.startsWith("Your ${chain.title} server")==true) throw error
            }
        }
        throw last ?: IllegalStateException("No ${chain.title} server could be reached. Try again later.")
    }
    /** The same read-only request for many items: sent together on a real server connection, otherwise one by one. */
    fun many(call: (String,JSONArray)->Any, method: String, params: List<JSONArray>): List<Any> =
        if(params.isEmpty()) emptyList() else (call as? ServerCall)?.many(method,params) ?: params.map { call(method,it) }
    /**
     * Raw transactions by id. On a real server connection they are requested in batches; otherwise (tests, other
     * callers) one at a time. Every transaction is checked against its id.
     */
    fun transactions(call: (String,JSONArray)->Any, ids: List<String>): Map<String,ByteArray> {
        val wanted=ids.distinct(); wanted.forEach { require(it.matches(Regex("[0-9a-f]{64}"))) }
        val hex=(call as? ServerCall)?.many("blockchain.transaction.get",wanted.map { JSONArray().put(it).put(false) })
            ?: wanted.map { call("blockchain.transaction.get",JSONArray().put(it).put(false)) }
        return wanted.zip(hex).associate { (id,value) ->
            val raw=hexBytes(value as String)
            require(Transaction(MainNetParams.get(),raw).txId.toString()==id) { "Previous transaction ID mismatch" }
            id to raw
        }
    }
    fun verifyChain(chain: Chain, call: (String,JSONArray)->Any) {
        call("server.version",JSONArray().put("TwistWallet").put("1.4"))
        val features=call("server.features",JSONArray()) as JSONObject
        require(features.getString("genesis_hash")==Chain.GENESIS) { "Server is on a different network" }
        val header=call("blockchain.block.header",JSONArray().put(Chain.SPLIT_HEIGHT)) as String
        require(headerHash(header)==chain.splitBlockHash) { "Server is not on the ${chain.title} chain" }
        // Bitcoin SV (2018) and eCash (2020) later split from Bitcoin Cash; a second checkpoint rules them out.
        chain.laterCheckpoint?.let { (height,hash) ->
            require(headerHash(call("blockchain.block.header",JSONArray().put(height)) as String)==hash) { "Server is not on the ${chain.title} chain" } }
    }
    fun headerHash(hex: String): String {
        require(hex.length==160 && hex.matches(Regex("[0-9a-fA-F]+")))
        return Sha256Hash.wrapReversed(Sha256Hash.hashTwice(hexBytes(hex))).toString()
    }
    fun hexBytes(hex: String): ByteArray { require(hex.length%2==0); return ByteArray(hex.length/2) { hex.substring(it*2,it*2+2).toInt(16).toByte() } }
}

/** Finds the wallet's used addresses (gap limit 20 per branch), balances and recent activity for one extra chain. */
internal object ChainScanner {
    private const val GAP=20
    private const val MAX_INDEX=5000
    private const val MAX_DETAILS=15
    private const val MAX_PREVIOUS=80

    /**
     * issuedReceive: the highest receiving address index this phone has handed out. Every address up to it is always
     * checked, plus the usual 20 beyond the last used one, so "New address" can be used without limit.
     */
    /** details=false skips the Activity descriptions (used when preparing a payment, which only needs addresses and balances). */
    fun scan(account: ChainAccount, call: (String,JSONArray)->Any, issuedReceive: Int = 0, details: Boolean = true): ChainSnapshot {
        val chain=account.chain
        val tipHeader=call("blockchain.headers.subscribe",JSONArray()) as JSONObject
        val tip=exactLong(tipHeader,"height"); require(tip>0)
        val used=mutableListOf<Pair<Int,Int>>(); val scripts=HashMap<String,TwistAddress>()
        val heights=LinkedHashMap<String,Long>()
        val next=IntArray(2)
        for(branch in 0..1) {
            var index=0; var gap=0; var lastUsed=-1
            fun more()=gap<GAP || (branch==0 && index<=issuedReceive)
            while(more()) {
                // Ask about a block of addresses at once (one round trip) instead of one address per round trip.
                val count=maxOf(GAP-gap,if(branch==0) issuedReceive-index+1 else 0).coerceIn(1,GAP)
                require(index+count-1<=MAX_INDEX) { "Too many addresses to scan" }
                val block=(index until index+count).map { account.address(branch,it) }
                val answers=ChainNetwork.many(call,"blockchain.scripthash.get_history",block.map { JSONArray().put(it.electrumHash) })
                for((k,address) in block.withIndex()) {
                    if(!more()) break
                    scripts[address.scriptHex]=address
                    val history=answers[k] as JSONArray
                    if(history.length()>0) {
                        used+=branch to index; lastUsed=index; gap=0
                        for(i in 0 until history.length()) { val entry=history.getJSONObject(i)
                            val txid=entry.getString("tx_hash"); require(txid.matches(Regex("[0-9a-f]{64}")))
                            val height=exactLong(entry,"height"); heights[txid]=maxOf(heights[txid] ?: Long.MIN_VALUE,height) }
                    } else gap++
                    index++
                }
            }
            next[branch]=lastUsed+1
        }
        var confirmed=0L; var unconfirmed=0L
        val balances=ChainNetwork.many(call,"blockchain.scripthash.get_balance",used.map { (branch,index) -> JSONArray().put(account.address(branch,index).electrumHash) })
        val rows=used.mapIndexed { k,(branch,index) ->
            val address=account.address(branch,index)
            val balance=balances[k] as JSONObject
            val c=exactLong(balance,"confirmed"); val u=exactLong(balance,"unconfirmed")
            require(c in 0..MAX_WISPS && u in -MAX_WISPS..MAX_WISPS)
            confirmed=Math.addExact(confirmed,c); unconfirmed=Math.addExact(unconfirmed,u)
            ChainAddressRow(branch,index,address,c)
        }
        val ordered=heights.entries.sortedByDescending { if(it.value<=0) Long.MAX_VALUE else it.value }.map { it.key to it.value }
        val history=if(details) describe(chain,scripts,ordered,tip,call,MAX_DETAILS) else ordered.map { (id,h) -> HistoryItem(id,h,null,if(h>0) (tip-h+1).coerceAtLeast(0) else 0) }
        return ChainSnapshot(chain,confirmed,unconfirmed,history,rows,next[0],next[1],tip,System.currentTimeMillis())
    }

    /**
     * Turns (txid, height) pairs, newest first, into history rows with the net effect on the given scripts, the other
     * side's address and block time. Only the first maxDetails rows are fetched in full. Display data only.
     */
    fun describe(chain: Chain, scripts: Map<String,TwistAddress>, ordered: List<Pair<String,Long>>, tip: Long,
                 call: (String,JSONArray)->Any, maxDetails: Int): List<HistoryItem> {
        val txCache=HashMap<String,Transaction>(); var previousFetched=0
        fun tx(id: String): Transaction = txCache.getOrPut(id) {
            val hex=call("blockchain.transaction.get",JSONArray().put(id).put(false)) as String
            require(hex.length in 20..4_000_000 && hex.length%2==0)
            Transaction(MainNetParams.get(),ChainNetwork.hexBytes(hex)).also { require(it.txId.toString()==id) { "Transaction ID mismatch" } }
        }
        val headerTimes=HashMap<Long,Long>()
        // Only an input that spends one of our own outputs changes our balance, and the transaction that created such an
        // output is always in our own history. Inputs from anywhere else (e.g. spam with hundreds of strangers' inputs)
        // are skipped without fetching anything.
        val ownTxids=ordered.map { it.first }.toSet()
        // Fetch the shown transactions together; any that fail are simply fetched (or skipped) one by one below.
        if(call is ServerCall) runCatching { ChainNetwork.transactions(call,ordered.take(maxDetails).map { it.first }).forEach { (id,raw) -> txCache[id]=Transaction(MainNetParams.get(),raw) } }
        fun blockTime(height: Long): Long? = if(height<=0) null else runCatching { headerTimes.getOrPut(height) {
            val header=ChainNetwork.hexBytes(call("blockchain.block.header",JSONArray().put(height)) as String)
            (header[68].toLong() and 255) or ((header[69].toLong() and 255) shl 8) or ((header[70].toLong() and 255) shl 16) or ((header[71].toLong() and 255) shl 24)
        } }.getOrNull()
        return ordered.mapIndexed { position,(txid,height) ->
            val plain=HistoryItem(txid,height,null,if(height>0) (tip-height+1).coerceAtLeast(0) else 0)
            if(position>=maxDetails) return@mapIndexed plain
            // The date comes from the block alone, so a row keeps it even if the transaction itself can't be read.
            val base=plain.copy(timestamp=blockTime(height))
            runCatching {
                val transaction=tx(txid)
                var net: Long?=0L; var ownTo: Pair<String,Long>?=null; var otherTo: Pair<String,Long>?=null; var ownTotal=0L
                transaction.outputs.forEach { output ->
                    val script=output.scriptBytes; val hex=script.joinToString("") { "%02x".format(it.toInt() and 255) }
                    val value=output.value.value
                    if(hex in scripts) { net=Math.addExact(net!!,value); ownTotal=Math.addExact(ownTotal,value); if(ownTo==null || value>ownTo!!.second) ownTo=scripts.getValue(hex).text to value }
                    else ChainAddress.fromScript(chain,script)?.let { text -> if(otherTo==null || value>otherTo!!.second) otherTo=text to value }
                }
                if(!transaction.isCoinBase) for(input in transaction.inputs) {
                    val outpoint=input.outpoint
                    if(outpoint.hash.toString() !in ownTxids) continue
                    if(previousFetched>=MAX_PREVIOUS) { net=null; break }
                    val previous=txCache[outpoint.hash.toString()] ?: run { previousFetched++; tx(outpoint.hash.toString()) }
                    val spent=previous.getOutput(outpoint.index)
                    val hex=spent.scriptBytes.joinToString("") { "%02x".format(it.toInt() and 255) }
                    if(hex in scripts) net=Math.subtractExact(net!!,spent.value.value)
                }
                val time=base.timestamp
                // A send is any loss with an output to someone else's address (small payments included).
                val sent=net!=null && net!! < 0L && otherTo!=null && !transaction.isCoinBase
                // Anything to another address counts as leaving the wallet, even outputs not in a standard address form.
                val outside=otherTo!=null || transaction.outputs.any { it.scriptBytes.joinToString("") { b -> "%02x".format(b.toInt() and 255) } !in scripts && it.value.value>0 }
                base.copy(coinbase=transaction.isCoinBase,netWisps=net,timestamp=time,toAddress=if(net==null) null else if(sent) otherTo?.first else ownTo?.first,
                    external=if(net==null || transaction.isCoinBase) null else outside,
                    moved=if(net!=null && net!!<=0L && !outside && !transaction.isCoinBase) ownTotal else null)
            }.getOrDefault(base)
        }
    }

    fun load(context: Context, chain: Chain): ChainSnapshot {
        val account=ChainAccountStore(context).read(chain) ?: error("${chain.title} is not set up yet")
        val issued=ChainReceiveIndex.issued(context,chain)
        return ChainNetwork.read(chain) { call -> scan(account,call,issued) }.also { ChainCache.save(context,it); runCatching { PaymentNotifications.observeChain(context,it) } }
    }
}

/** Last snapshot per chain, kept on the phone so balances show instantly while an update runs. Display only. */
internal object ChainCache {
    private const val PREFS="chain-cache"
    fun save(context: Context, snapshot: ChainSnapshot) {
        val json=JSONObject().put("confirmed",snapshot.confirmed).put("unconfirmed",snapshot.unconfirmed).put("next",snapshot.nextReceive)
            .put("nextChange",snapshot.nextChange).put("tip",snapshot.tip).put("at",snapshot.at)
        json.put("addresses",JSONArray().apply { snapshot.addresses.forEach { put(JSONObject().put("b",it.branch).put("i",it.index).put("c",it.confirmed)) } })
        json.put("history",JSONArray().apply { snapshot.history.take(30).forEach { h -> put(JSONObject().put("id",h.txid).put("h",h.height)
            .put("cb",h.coinbase ?: JSONObject.NULL).put("net",h.netWisps ?: JSONObject.NULL).put("t",h.timestamp ?: JSONObject.NULL).put("to",h.toAddress ?: JSONObject.NULL)
            .put("ext",h.external ?: JSONObject.NULL).put("mv",h.moved ?: JSONObject.NULL)) } })
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString(snapshot.chain.name,json.toString()).remove("stale:"+snapshot.chain.name).apply()
    }
    /** After a send, the next visit must rescan even if the last scan was recent. */
    fun markStale(context: Context, chain: Chain) { context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean("stale:"+chain.name,true).apply() }
    /** True when the saved snapshot is under a minute old and nothing has been sent since. */
    fun fresh(context: Context, chain: Chain, at: Long?, now: Long): Boolean =
        at!=null && now-at in 0..60_000L && !context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("stale:"+chain.name,false)
    fun read(context: Context, chain: Chain): ChainSnapshot? = runCatching {
        val account=ChainAccountStore(context).read(chain) ?: return null
        val json=JSONObject(context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString(chain.name,null) ?: return null)
        val tip=json.getLong("tip")
        val addresses=json.getJSONArray("addresses").let { a -> (0 until a.length()).map { val o=a.getJSONObject(it); ChainAddressRow(o.getInt("b"),o.getInt("i"),account.address(o.getInt("b"),o.getInt("i")),o.getLong("c")) } }
        val history=json.getJSONArray("history").let { a -> (0 until a.length()).map { val o=a.getJSONObject(it); val h=o.getLong("h")
            HistoryItem(o.getString("id"),h,if(o.isNull("cb")) null else o.getBoolean("cb"),if(h>0) (tip-h+1).coerceAtLeast(0) else 0,
                if(o.isNull("net")) null else o.getLong("net"),if(o.isNull("t")) null else o.getLong("t"),if(o.isNull("to")) null else o.getString("to"),
                if(o.isNull("ext")) null else o.optBoolean("ext"),if(o.isNull("mv")) null else o.optLong("mv").takeIf { it in 0..MAX_WISPS }) } }
        ChainSnapshot(chain,json.getLong("confirmed"),json.getLong("unconfirmed"),history,addresses,json.getInt("next"),json.getInt("nextChange"),tip,json.getLong("at"))
    }.getOrNull()
}

/**
 * The highest Bitcoin / Bitcoin Cash receiving address index handed out on this phone (by Receive / New address).
 * Scans always cover every handed-out address, so payments to any of them are found however many are issued.
 */
internal object ChainReceiveIndex {
    private fun prefs(context: Context) = context.getSharedPreferences("chain-receive",Context.MODE_PRIVATE)
    fun issued(context: Context, chain: Chain): Int = prefs(context).getInt(chain.name,0).coerceIn(0,4900)
    /** The address to show: the last one handed out, or the first unused one if that is further on. */
    fun current(context: Context, chain: Chain, nextUnused: Int): Int = maxOf(issued(context,chain),nextUnused)
    /** "New address": move on to the next index and remember it. */
    fun next(context: Context, chain: Chain, nextUnused: Int): Int {
        val index=(current(context,chain,nextUnused)+1).coerceAtMost(4900)
        prefs(context).edit().putInt(chain.name,index).apply()
        return index
    }
}

/** A server connection used as a plain call function, which can also send many read-only lookups at once. */
internal class ServerCall(private val connection: FulcrumConnection) : (String,JSONArray)->Any {
    override fun invoke(method: String, params: JSONArray): Any = connection.call(method,params)
    fun many(method: String, params: List<JSONArray>): List<Any> = connection.callMany(method,params)
}
