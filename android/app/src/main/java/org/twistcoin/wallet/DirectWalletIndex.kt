package org.twistcoin.wallet

import org.bitcoinj.core.TransactionConfidence
import org.bitcoinj.core.Sha256Hash
import org.json.JSONArray
import org.json.JSONObject

/** Read adapter for a completed local public-script SPV scan. It cannot broadcast. */
internal class DirectWalletIndex(private val snapshot: DirectWalletSnapshot, owners: List<TwistAddress>,
                                private val genesis: String = ExplorerRepository.GENESIS) {
    private val ownersByHash=owners.associateBy { it.electrumHash }
    init {
        require(owners.size in 1..1000 && ownersByHash.size == owners.size)
        require(snapshot.header.matches(Regex("[0-9a-f]{160}")))
        require(snapshot.wallet.keyChainGroupSize == 0)
        require(owners.all { owner -> snapshot.wallet.watchedScripts.any { it.program.contentEquals(owner.script) } })
    }
    fun call(method: String, params: JSONArray): Any = when(method) {
        "server.features" -> JSONObject().put("genesis_hash",genesis).put("hash_function","sha256")
        "blockchain.headers.subscribe" -> JSONObject().put("height",snapshot.tip.height).put("hex",snapshot.header)
        "blockchain.scripthash.listunspent" -> {
            val owner=ownersByHash[params.getString(0)] ?: throw UnscannedAddressException()
            val list=JSONArray()
            snapshot.wallet.getWatchedOutputs(false).filter { it.scriptBytes.contentEquals(owner.script) }.forEach { output ->
                val tx=output.parentTransaction ?: error("Missing previous transaction")
                val confidence=tx.confidence
                if(confidence.confidenceType == TransactionConfidence.ConfidenceType.BUILDING) {
                    require(confidence.appearedAtChainHeight in 1..snapshot.tip.height)
                    list.put(JSONObject().put("tx_hash",tx.txId.toString()).put("tx_pos",output.index)
                        .put("value",output.value.value).put("height",confidence.appearedAtChainHeight))
                }
            }
            list
        }
        "blockchain.scripthash.get_history" -> {
            val owner=ownersByHash[params.getString(0)] ?: throw UnscannedAddressException()
            val list=JSONArray()
            val transactions=snapshot.wallet.getTransactions(true)
            transactions.filter { tx ->
                tx.outputs.any { it.scriptBytes.contentEquals(owner.script) } || tx.inputs.any { input ->
                    input.connectedOutput?.scriptBytes?.contentEquals(owner.script) == true
                }
            }.forEach { tx ->
                val confidence=tx.confidence
                if(confidence.confidenceType != TransactionConfidence.ConfidenceType.DEAD)
                    list.put(JSONObject().put("tx_hash",tx.txId.toString()).put("height",
                        if(confidence.confidenceType == TransactionConfidence.ConfidenceType.BUILDING) confidence.appearedAtChainHeight else 0))
            }
            list
        }
        "blockchain.transaction.get" -> {
            val id=params.getString(0)
            require(id.matches(Regex("[0-9a-f]{64}")))
            val tx=snapshot.wallet.getTransaction(Sha256Hash.wrap(id)) ?: error("Transaction was not observed")
            check(tx.confidence.confidenceType != TransactionConfidence.ConfidenceType.DEAD) { "Transaction was replaced or conflicted" }
            tx.bitcoinSerialize().joinToString("") { "%02x".format(it) }
        }
        else -> error("Direct read index does not support this operation")
    }
}

internal class UnscannedAddressException : IllegalArgumentException("Address is outside the completed public scan")
