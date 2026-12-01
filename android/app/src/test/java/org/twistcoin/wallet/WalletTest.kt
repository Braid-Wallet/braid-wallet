package org.twistcoin.wallet

import org.junit.Test
import org.junit.Assert.*
import org.bitcoinj.core.Base58
import org.bitcoinj.core.Bech32
import org.json.JSONObject

class WalletTest {
    private val fixture = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
    @Test fun exampleAddressMatchesCoreAndElectrum() {
        assertEquals("001461ee494297ad061535e11c719f7668eef6ac6286",fixture.scriptHex)
        assertEquals("967325582a93fc6b4427fc68630f6d1e6ec41f987eb74ade2d1daad7a1f9a958",fixture.electrumHash)
        assertEquals(fixture.text,TwistAddress.parse(fixture.text.uppercase()).text)
    }
    @Test fun rejectsBadChecksumMixedCaseAndWrongNetwork() {
        listOf(fixture.text.dropLast(1)+"q", "Tw"+fixture.text.drop(2), Base58.encodeChecked(0,ByteArray(20)), Bech32.encode(Bech32.Encoding.BECH32,"bc",Bech32.decode(fixture.text).data)).forEach { value ->
            assertThrows(Exception::class.java) { TwistAddress.parse(value) }
        }
    }
    @Test fun conventionalAddressFamiliesAndWitnessRules() {
        assertTrue(TwistAddress.parse(Base58.encodeChecked(65,ByteArray(20))).scriptHex.startsWith("76a914"))
        assertTrue(TwistAddress.parse(Base58.encodeChecked(63,ByteArray(20))).scriptHex.startsWith("a914"))
        // 32 zero bytes occupy 52 symbols with four zero padding bits.
        val symbols = ByteArray(53)
        assertEquals(34,TwistAddress.parse(Bech32.encode(Bech32.Encoding.BECH32,"tw",symbols)).script.size)
        symbols[0] = 1
        assertTrue(TwistAddress.parse(Bech32.encode(Bech32.Encoding.BECH32M,"tw",symbols)).scriptHex.startsWith("5120"))
        assertThrows(Exception::class.java) { TwistAddress.parse(Bech32.encode(Bech32.Encoding.BECH32,"tw",symbols)) }
        symbols[52] = 1
        assertThrows(Exception::class.java) { TwistAddress.parse(Bech32.encode(Bech32.Encoding.BECH32M,"tw",symbols)) }
        symbols[0] = 2
        assertThrows(Exception::class.java) { TwistAddress.parse(Bech32.encode(Bech32.Encoding.BECH32M,"tw",symbols)) }
    }
    private fun response(): JSONObject = JSONObject("""{"validateaddress":{"isvalid":true,"scriptPubKey":"${fixture.scriptHex}"},"electrumScripthash":"${fixture.electrumHash}","txHistory":{"balanceSat":334000000000,"txCount":167,"txids":[],"blockHeightsByTxid":{}}}""")
    @Test fun integerBalanceFormattingAndZeroRemainDistinct() {
        val snapshot = ExplorerRepository.parseSnapshot(fixture,response(),33412,0) { JSONObject() }
        assertEquals("3340.00000000",formatTwist(snapshot.confirmedWisps))
        assertEquals(167,snapshot.txCount.toInt())
        val zero = response().apply { getJSONObject("txHistory").put("balanceSat",0) }
        assertEquals(0L,ExplorerRepository.parseSnapshot(fixture,zero,33412,0) { JSONObject() }.confirmedWisps)
        assertEquals("-0.00000001",formatTwist(-1))
    }
    @Test fun rejectsServerErrorsMissingBalanceAndScriptMismatch() {
        val broken = response().apply { getJSONObject("txHistory").remove("balanceSat") }
        assertThrows(Exception::class.java) { ExplorerRepository.parseSnapshot(fixture,broken,33412,0) { JSONObject() } }
        val errors = response().apply { getJSONObject("txHistory").put("errors",org.json.JSONArray().put("offline")) }
        assertThrows(Exception::class.java) { ExplorerRepository.parseSnapshot(fixture,errors,33412,0) { JSONObject() } }
        val mismatch = response().apply { put("electrumScripthash","wrong") }
        assertThrows(Exception::class.java) { ExplorerRepository.parseSnapshot(fixture,mismatch,33412,0) { JSONObject() } }
    }
}
