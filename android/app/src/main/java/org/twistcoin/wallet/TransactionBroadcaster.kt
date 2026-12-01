package org.twistcoin.wallet

import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.json.JSONArray
import org.json.JSONObject

/** Only call after explicit Send confirmation and fresh verified signing; never automatically retry. */
internal class TransactionBroadcaster(private val journal: BroadcastJournal, private val call: (String,JSONArray) -> Any,
                                      private val expectedGenesis: String = ExplorerRepository.GENESIS) {
    constructor(journal: BroadcastJournal,call: (String,JSONArray)->Any): this(journal,call,ExplorerRepository.GENESIS)
    fun submit(signed: ByteArray, reviewedTxid: String, singleAttempt: Boolean = false): String {
        require(signed.size in 10..100_000 && reviewedTxid.matches(Regex("[0-9a-f]{64}")))
        val transaction = Transaction(MainNetParams.get(),signed)
        transaction.verify()
        require(transaction.txId.toString() == reviewedTxid && transaction.bitcoinSerialize().contentEquals(signed))
        require(transaction.inputs.all { it.hasWitness() || it.scriptSig.program.isNotEmpty() })
        val features = call("server.features",JSONArray()) as JSONObject
        require(features.getString("genesis_hash") == expectedGenesis)
        // Persist uncertainty BEFORE transmission: a crash/timeout cannot cause an automatic resend.
        val inputs = transaction.inputs.map { "${it.outpoint.hash}:${it.outpoint.index}" }.toSet()
        require(inputs.size == transaction.inputs.size)
        journal.begin(reviewedTxid,inputs,requireEmpty=singleAttempt)
        val hex = signed.joinToString("") { "%02x".format(it.toInt() and 255) }
        val response = call("blockchain.transaction.broadcast",JSONArray().put(hex)) as String
        require(response == reviewedTxid) { "Unexpected broadcast reply; transaction outcome is unknown" }
        journal.accepted(reviewedTxid)
        return reviewedTxid
    }
}
