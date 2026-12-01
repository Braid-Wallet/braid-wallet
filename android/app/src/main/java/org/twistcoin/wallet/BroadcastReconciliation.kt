package org.twistcoin.wallet
import org.json.JSONArray
import org.json.JSONObject
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams

/** Positive server lookup only; absent/error results never release inputs or trigger retries. */
internal class BroadcastReconciliation(private val journal: BroadcastJournal, private val call: (String,JSONArray)->Any, private val nanoTime: ()->Long) {
    constructor(journal: BroadcastJournal, call: (String,JSONArray)->Any): this(journal,call,System::nanoTime)
    fun check(): Map<String,BroadcastStatus> {
        val features=call("server.features",JSONArray()) as JSONObject
        require(features.getString("genesis_hash")==ExplorerRepository.GENESIS)
        val pending=journal.pendingForReconciliation()

        val started=nanoTime()
        for(id in pending) {
            if(nanoTime()-started > 60_000_000_000L) break
            val hex=try { call("blockchain.transaction.get",JSONArray().put(id).put(false)) as String }
                catch(cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch(error: Exception) { journal.reconciliationAttempted(id); continue }
            journal.reconciliationAttempted(id)
            require(hex.length in 20..200_000 && hex.length%2==0 && hex.matches(Regex("[0-9a-fA-F]+")))
            val raw=hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val transaction=Transaction(MainNetParams.get(),raw)
            transaction.verify()
            require(transaction.txId.toString()==id && transaction.bitcoinSerialize().contentEquals(raw))
            journal.accepted(id)
        }
        return journal.read()
    }
}


