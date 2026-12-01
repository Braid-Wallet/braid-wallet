package org.twistcoin.wallet

import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.json.*
import org.junit.Test
import org.junit.Assert.*

class FulcrumSpendTest {
    @Test fun rejectsSameHeightReorganization() {
        var headers = 0
        val repository = FulcrumSpendRepository { method,_ -> when(method) {
            "server.features" -> JSONObject().put("genesis_hash",ExplorerRepository.GENESIS).put("hash_function","sha256")
            "blockchain.headers.subscribe" -> JSONObject().put("height",200).put("hex",if(headers++ == 0) "00".repeat(80) else "11".repeat(80))
            "blockchain.scripthash.listunspent" -> JSONArray()
            else -> error("Unexpected request")
        } }
        assertThrows(IllegalArgumentException::class.java) { repository.load(owner) }
    }
    private val owner = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
    private val raw = "0100000001"+"00".repeat(32)+"ffffffff020101ffffffff01"+"102700000000000016"+owner.scriptHex+"00000000"
    private val id = Transaction(MainNetParams.get(),raw.chunked(2).map { it.toInt(16).toByte() }.toByteArray()).txId.toString()
    private fun entry() = JSONObject().put("tx_hash",id).put("tx_pos",0).put("value",10_000).put("height",1)
    private fun repository(entries: JSONArray = JSONArray().put(entry()), wrongNetwork: Boolean = false, changedTip: Boolean = false): FulcrumSpendRepository {
        var tipCalls = 0
        return FulcrumSpendRepository { method,params ->
            when(method) {
                "server.features" -> JSONObject().put("genesis_hash",if(wrongNetwork) "00".repeat(32) else ExplorerRepository.GENESIS).put("hash_function","sha256")
                "blockchain.headers.subscribe" -> JSONObject().put("height",if(changedTip && tipCalls++ > 0) 201 else 200).put("hex","00".repeat(80))
                "blockchain.scripthash.listunspent" -> { assertEquals(owner.electrumHash,params.getString(0)); entries }
                "blockchain.transaction.get" -> { assertEquals(id,params.getString(0)); assertFalse(params.getBoolean(1)); raw }
                else -> error("Unexpected method")
            }
        }
    }
    @Test fun retrievesAndVerifiesRawPreviousOutput() {
        val result = repository().load(owner)
        assertEquals(200,result.tip)
        assertEquals(10_000,result.outputs.single().claim.value)
        assertTrue(result.outputs.single().coinbase)
        assertEquals(setOf(id),result.previous.keys)
    }
    @Test fun rejectsWrongNetworkDuplicateAmountAndChangedTip() {
        assertThrows(IllegalArgumentException::class.java) { repository(wrongNetwork=true).load(owner) }
        assertThrows(IllegalArgumentException::class.java) { repository(JSONArray().put(entry()).put(entry())).load(owner) }
        assertThrows(IllegalArgumentException::class.java) { repository(JSONArray().put(entry().put("value",9999))).load(owner) }
        assertThrows(IllegalArgumentException::class.java) { repository(changedTip=true).load(owner) }
    }
    @Test fun validatesRpcReplyIdsAndErrors() {
        assertEquals("ok",FulcrumConnection.parseReply(JSONObject().put("id",1).put("result","ok"),1))
        assertThrows(IllegalArgumentException::class.java) { FulcrumConnection.parseReply(JSONObject().put("id",2).put("result","ok"),1) }
        assertThrows(IllegalArgumentException::class.java) { FulcrumConnection.parseReply(JSONObject().put("id",1).put("error",JSONObject().put("code",-1)),1) }
        assertThrows(IllegalArgumentException::class.java) { FulcrumConnection.parseReply(JSONObject().put("id",1).put("result",JSONObject.NULL),1) }
        assertThrows(IllegalArgumentException::class.java) { FulcrumEndpoint("https://node.twistcoin.org") }
    }
}
