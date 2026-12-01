package org.twistcoin.wallet
import org.json.*
import org.junit.Test
import org.junit.Assert.*

class FulcrumDiscoveryTest {
    @Test fun recoveryRangeFindsHistoryBeyondInitialTwentyUnusedAddresses() {
        val restored=RecoveryDescriptor.decode(RecoveryDescriptor(8433,51,27).encode())
        var branch=-1; var index=-1
        val client=FulcrumDiscovery { method,_ -> when(method) {
            "server.features" -> JSONObject().put("genesis_hash",ExplorerRepository.GENESIS).put("hash_function","sha256")
            "blockchain.headers.subscribe" -> JSONObject().put("height",200).put("hex","00".repeat(80))
            "blockchain.scripthash.get_history" -> if(branch==0 && index==45) JSONArray().put(JSONObject().put("tx_hash","11".repeat(32)).put("height",1)) else JSONArray()
            else -> error("Unexpected method")
        } }
        val result=client.scan(AddressIndices(restored.receiveIssued,restored.changeIssued,true)) { b,i ->
            branch=b; index=i; TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        }
        assertEquals(45,result.receive.lastUsed)
        assertEquals(51,result.receive.nextIndex)
        assertEquals(27,result.change.nextIndex)
        assertTrue(result.receive.scanned>45)
    }
    @Test fun scansBothBranchesAndTreatsPendingHistoryAsUsed() {
        val owner = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        var requests=0
        val client = FulcrumDiscovery { method,_ -> when(method) {
            "server.features" -> JSONObject().put("genesis_hash",ExplorerRepository.GENESIS).put("hash_function","sha256")
            "blockchain.headers.subscribe" -> JSONObject().put("height",200).put("hex","00".repeat(80))
            "blockchain.scripthash.get_history" -> if(requests++ == 0) JSONArray().put(JSONObject().put("tx_hash","11".repeat(32)).put("height",-1)) else JSONArray()
            else -> error("Unexpected method")
        } }
        val result=client.scan(AddressIndices()) { _,_ -> owner }
        assertEquals(1,result.receive.nextIndex)
        assertEquals(0,result.change.nextIndex)
        assertEquals(41,requests)
    }
    @Test fun rejectsFutureHistoryHeight() {
        val client = FulcrumDiscovery { method,_ -> when(method) {
            "server.features" -> JSONObject().put("genesis_hash",ExplorerRepository.GENESIS).put("hash_function","sha256")
            "blockchain.headers.subscribe" -> JSONObject().put("height",200).put("hex","00".repeat(80))
            else -> JSONArray().put(JSONObject().put("tx_hash","11".repeat(32)).put("height",201))
        } }
        assertThrows(IllegalArgumentException::class.java) { client.scan(AddressIndices()) { _,_ -> TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS) } }
    }
    @Test fun timeoutAfterFinalReplyDoesNotReturnCompletedRecovery() {
        var elapsed=0L
        var headers=0
        val network: (String,JSONArray)->Any = { method,_ -> when(method) {
            "server.features" -> JSONObject().put("genesis_hash",ExplorerRepository.GENESIS).put("hash_function","sha256")
            "blockchain.headers.subscribe" -> {
                if(++headers==2) elapsed=60_000_000_001L
                JSONObject().put("height",200).put("hex","00".repeat(80))
            }
            else -> JSONArray()
        } }
        val client=FulcrumDiscovery(network,{ elapsed })
        assertThrows(IllegalArgumentException::class.java) {
            client.scan(AddressIndices()) { _,_ -> TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS) }
        }
        assertEquals(2,headers)
    }
}

