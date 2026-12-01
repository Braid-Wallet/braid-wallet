package org.twistcoin.wallet

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger

class TransactionDetailsTest {
    private val address = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
    private fun sample() = JSONObject(javaClass.getResourceAsStream("/mining-reward.json")!!.bufferedReader().use { it.readText() })
    @Test fun preservedCoreCoinbaseMatchesExactAmountAndScript() {
        val json = sample()
        val result = parseTransactionDetails(json,json.getString("txid"),address)
        assertTrue(result.coinbase)
        assertEquals(20_00000000L,result.receivedWisps)
        assertEquals(1,result.matchingOutputs)
        assertEquals(2,result.totalOutputs)
        assertEquals(165L,result.virtualBytes)
        // The explorer's BTC-labelled negative coinbase fee is intentionally not used.
    }
    @Test fun exactSmallOutputsAreSummedAndUnrelatedScriptsExcluded() {
        val json = sample()
        val outputs = json.getJSONArray("vout")
        outputs.getJSONObject(0).put("value","0.00000001")
        outputs.put(JSONObject(outputs.getJSONObject(0).toString()).put("value","0.00000002"))
        outputs.getJSONObject(1).put("value","123.45678900")
        assertEquals(3L,parseTransactionDetails(json,json.getString("txid"),address).receivedWisps)
    }
    @Test fun wrongIdNegativeFractionalAndOverflowAmountsAreRejected() {
        val json = sample()
        assertThrows(IllegalArgumentException::class.java) { parseTransactionDetails(json,"a".repeat(64),address) }
        listOf("-1","0.000000001","999999999999999999999").forEach { amount ->
            val changed = sample().apply { getJSONArray("vout").getJSONObject(0).put("value",amount) }
            assertThrows(Exception::class.java) { parseTransactionDetails(changed,changed.getString("txid"),address) }
        }
    }
    @Test fun detailsLoadChecksNetworkBeforeRequestingTransaction() = runBlocking {
        val queries = AtomicInteger()
        val repository = ExplorerRepository { path ->
            if (path == "/api/block/0") JSONObject().put("hash","wrong") else { queries.incrementAndGet(); sample() }
        }
        try { repository.loadTransaction(sample().getString("txid"),address); fail("Must reject wrong network") } catch (_: IllegalArgumentException) { }
        assertEquals(0,queries.get())
    }
}
