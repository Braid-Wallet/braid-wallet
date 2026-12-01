package org.twistcoin.wallet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class AccountOverview(val tip: Long, val confirmed: Long, val immature: Long, val pending: Long,
    val reserved: Long, val available: Long, val history: List<Pair<String,Long>>) {
    companion object {
        fun summarize(tip: Long, outputs: List<VerifiedOutput>, reservations: Set<String>, history: List<Pair<String,Long>>): AccountOverview {
            require(tip >= 0 && outputs.map { it.claim.txid to it.claim.index }.distinct().size == outputs.size)
            var confirmed=0L; var immature=0L; var pending=0L; var reserved=0L; var available=0L
            outputs.forEach { output ->
                val claim=output.claim
                require(claim.value in 1..MAX_WISPS && claim.height in 0..tip)
                if(claim.height==0L) pending=Math.addExact(pending,claim.value)
                else {
                    confirmed=Math.addExact(confirmed,claim.value)
                    if(output.coinbase && tip-claim.height+1 < 100) immature=Math.addExact(immature,claim.value)
                    else if("${claim.txid}:${claim.index}" in reservations) reserved=Math.addExact(reserved,claim.value)
                    else available=Math.addExact(available,claim.value)
                }
            }
            require(Math.addExact(confirmed,pending) <= MAX_WISPS)
            require(confirmed == Math.addExact(Math.addExact(immature,reserved),available))
            require(history.map { it.first }.distinct().size==history.size)
            return AccountOverview(tip,confirmed,immature,pending,reserved,available,history.sortedByDescending { if(it.second<=0) Long.MAX_VALUE else it.second })
        }
    }
}

internal class AccountOverviewRepository(private val context: Context, private val call: (String,JSONArray)->Any) {
    fun load(account: PublicWalletAccount): AccountOverview = loadOutputs(account).let { (tip,outputs,history) ->
        AccountOverview.summarize(tip,outputs,BroadcastJournal(context).reservedInputs(),history)
    }
    internal fun loadOutputs(account: PublicWalletAccount): Triple<Long,List<VerifiedOutput>,List<Pair<String,Long>>> {
        val store=AddressIndexStore(context,account.walletId)
        require(store.exists()); val indices=store.read()
        require(!indices.discoveryRequired && indices.receive+indices.change > 0)
        val outputs=mutableListOf<VerifiedOutput>(); val history=mutableMapOf<String,Long>()
        var tip: Long?=null; var header: String?=null
        val started=System.nanoTime()
        for(branch in 0..1) for(index in 0 until if(branch==0) indices.receive else indices.change) {
            require(System.nanoTime()-started <= 60_000_000_000L)
            val address=account.address(branch,index)
            val snapshot=FulcrumSpendRepository(call).load(address)
            if(tip==null) { tip=snapshot.tip; header=snapshot.header }
            require(tip==snapshot.tip && header==snapshot.header)
            require(outputs.size + snapshot.outputs.size <= 5000) { "Account output count exceeds the scan limit" }
            outputs+=snapshot.outputs
            val entries=call("blockchain.scripthash.get_history",JSONArray().put(address.electrumHash)) as JSONArray
            require(entries.length() <= 10_000)
            val ids=mutableSetOf<String>()
            for(position in 0 until entries.length()) {
                val entry=entries.getJSONObject(position); val id=entry.getString("tx_hash"); val height=exactLong(entry,"height")
                require(id.matches(Regex("[0-9a-f]{64}")) && ids.add(id) && height in -1..snapshot.tip)
                require(history[id]==null || history[id]==height)
                history[id]=height
            }
            require(history.size <= 10_000)
        }
        val final=call("blockchain.headers.subscribe",JSONArray()) as JSONObject
        require(exactLong(final,"height")==tip && final.getString("hex").equals(header,true))
        require(System.nanoTime()-started <= 60_000_000_000L) { "Account scan timed out" }
        return Triple(tip!!,outputs,history.toList())
    }
}

