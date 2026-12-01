package org.twistcoin.wallet

import org.json.JSONArray
import org.json.JSONObject

internal data class SpendSnapshot(val tip: Long, val outputs: List<VerifiedOutput>, val previous: Map<String,ByteArray>, val header: String)

/** Server status is trusted index data, not a proof of confirmation or continued unspent status. */
internal class FulcrumSpendRepository(private val call: (String,JSONArray) -> Any,
                                    private val expectedGenesis: String = ExplorerRepository.GENESIS) {
    constructor(call: (String,JSONArray)->Any): this(call,ExplorerRepository.GENESIS)
    fun load(owner: TwistAddress): SpendSnapshot {
        val features = call("server.features",JSONArray()) as JSONObject
        require(features.getString("genesis_hash") == expectedGenesis) { "Server is on a different network" }
        require(features.getString("hash_function") == "sha256")
        val initialHeader = call("blockchain.headers.subscribe",JSONArray()) as JSONObject
        val tip = exactLong(initialHeader,"height")
        val header = initialHeader.getString("hex")
        require(header.matches(Regex("[0-9a-fA-F]{160}"))) { "Invalid chain header" }
        require(tip >= 0)
        val entries = call("blockchain.scripthash.listunspent",JSONArray().put(owner.electrumHash)) as JSONArray
        require(entries.length() <= 5000) { "Too many outputs for this request" }
        val claims = (0 until entries.length()).map { index ->
            val json = entries.getJSONObject(index)
            OutputClaim(json.getString("tx_hash"),Math.toIntExact(exactLong(json,"tx_pos")),exactLong(json,"value"),exactLong(json,"height"))
        }
        require(claims.map { it.txid to it.index }.distinct().size == claims.size) { "Duplicate server output" }
        val previous = mutableMapOf<String,ByteArray>()
        var receivedBytes = 0
        val outputs = claims.map { claim ->
            require(claim.txid.matches(Regex("[0-9a-f]{64}")) && claim.index >= 0 && claim.value in 1..MAX_WISPS && claim.height in 0..tip)
            val raw = previous.getOrPut(claim.txid) {
                val hex = call("blockchain.transaction.get",JSONArray().put(claim.txid).put(false)) as String
                require(hex.length in 20..2_000_000 && hex.length % 2 == 0 && hex.matches(Regex("[0-9a-fA-F]+")))
                receivedBytes = Math.addExact(receivedBytes,hex.length/2)
                require(receivedBytes <= 8_000_000) { "Previous transaction data exceeds request limit" }
                hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            }
            PreviousOutputVerifier.verify(claim,raw,owner,tip)
        }
        val finalHeader = call("blockchain.headers.subscribe",JSONArray()) as JSONObject
        val finalTip = exactLong(finalHeader,"height")
        require(finalTip == tip && finalHeader.getString("hex").equals(header,true)) { "Chain tip changed; refresh before reviewing a send" }
        return SpendSnapshot(tip,outputs,previous.toMap(),header.lowercase())
    }
}
