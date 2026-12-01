package org.twistcoin.wallet

import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*

class ExactNumbersTest {
    private val address = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
    private fun response() = JSONObject().put("validateaddress",JSONObject().put("isvalid",true).put("scriptPubKey",address.scriptHex))
        .put("electrumScripthash",address.electrumHash).put("txHistory",JSONObject().put("balanceSat",0).put("txCount",0).put("txids",org.json.JSONArray()).put("blockHeightsByTxid",JSONObject()))
    @Test fun integerFieldsRejectFractionsOverflowAndMissingValues() {
        assertEquals(1L,exactLong(JSONObject().put("value","1"),"value"))
        listOf("1.5","9223372036854775808","NaN","true").forEach { value ->
            assertThrows(IllegalArgumentException::class.java) { exactLong(JSONObject().put("value",value),"value") }
        }
        assertThrows(IllegalArgumentException::class.java) { exactLong(JSONObject(),"missing") }
    }
    @Test fun absentPendingIsUnknownButExplicitZeroRemainsZero() {
        assertNull(ExplorerRepository.parseSnapshot(address,response(),100,0).pendingWisps)
        val zero = response().apply { getJSONObject("txHistory").put("unconfirmedBalanceSat",0) }
        assertEquals(0L,ExplorerRepository.parseSnapshot(address,zero,100,0).pendingWisps)
        val bad = response().apply { getJSONObject("txHistory").put("unconfirmedBalanceSat","invalid") }
        assertThrows(IllegalArgumentException::class.java) { ExplorerRepository.parseSnapshot(address,bad,100,0) }
        val fractional = response().apply { getJSONObject("txHistory").put("balanceSat",1.5) }
        assertThrows(IllegalArgumentException::class.java) { ExplorerRepository.parseSnapshot(address,fractional,100,0) }
    }
}
