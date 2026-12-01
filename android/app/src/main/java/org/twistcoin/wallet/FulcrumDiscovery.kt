package org.twistcoin.wallet

import org.json.JSONArray
import org.json.JSONObject

internal data class AccountDiscovery(val receive: BranchDiscovery, val change: BranchDiscovery)
internal class FulcrumDiscovery(private val call: (String,JSONArray) -> Any, private val nanoTime: () -> Long) {
    constructor(call: (String,JSONArray) -> Any): this(call,System::nanoTime)
    fun scan(indices: AddressIndices, addressAt: (Int,Int) -> TwistAddress): AccountDiscovery {
        val started=nanoTime()
        val features = call("server.features",JSONArray()) as JSONObject
        require(features.getString("genesis_hash") == ExplorerRepository.GENESIS && features.getString("hash_function") == "sha256")
        val initial = call("blockchain.headers.subscribe",JSONArray()) as JSONObject
        val height = exactLong(initial,"height")
        val header = initial.getString("hex")
        require(height >= 0 && header.matches(Regex("[0-9a-fA-F]{160}")))
        fun branch(branch: Int, next: Int) = AddressDiscovery.scan(next,{ index ->
            require(nanoTime()-started <= 60_000_000_000L) { "Recovery scan timed out" }
            val address = addressAt(branch,index)
            val history = call("blockchain.scripthash.get_history",JSONArray().put(address.electrumHash)) as JSONArray
            require(history.length() <= 10_000)
            val ids = mutableSetOf<String>()
            for(position in 0 until history.length()) {
                val item = history.getJSONObject(position)
                val id = item.getString("tx_hash")
                require(id.matches(Regex("[0-9a-f]{64}")) && ids.add(id))
                require(exactLong(item,"height") in -1..height)
            }
            history.length() > 0
        })
        val result = AccountDiscovery(branch(0,indices.receive),branch(1,indices.change))
        val final = call("blockchain.headers.subscribe",JSONArray()) as JSONObject
        require(exactLong(final,"height") == height && final.getString("hex").equals(header,true)) { "Chain changed during recovery scan" }
        require(nanoTime()-started <= 60_000_000_000L) { "Recovery scan timed out" }
        return result
    }
}


