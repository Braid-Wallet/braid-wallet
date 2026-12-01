package org.twistcoin.wallet

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChainSupportTest {
    private val abandon = (List(11) { "abandon" } + "about")

    @Test fun cashAddrMatchesSpecificationVectors() {
        // bitcoincash.org cashaddr.md: legacy address -> CashAddr
        val vectors = mapOf(
            "1BpEi6DfDAUFd7GtittLSdBeYJvcoaVggu" to "bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a",
            "1KXrWXciRDZUpQwQmuM1DbwsKDLYAYsVLR" to "bitcoincash:qr95sy3j9xwd2ap32xkykttr4cvcu7as4y0qverfuy",
            "16w1D5WRVKJuZUsSRzdLp9w3YGcgoxDXb" to "bitcoincash:qqq3728yw0y47sqn6l2na30mcw6zm78dzqre909m2r",
            "3CWFddi6m4ndiGyKqzYvsFYagqDLPVMTzC" to "bitcoincash:ppm2qsznhks23z7629mms6s4cwef74vcwvn0h829pq",
            "3LDsS579y7sruadqu11beEJoTjdFiFCdX4" to "bitcoincash:pr95sy3j9xwd2ap32xkykttr4cvcu7as4yc93ky28e",
            "31nwvkZwyPdgzjBJZXfDmSWsC4ZLKpYyUw" to "bitcoincash:pqq3728yw0y47sqn6l2na30mcw6zm78dzq5ucqzc37")
        vectors.forEach { (legacy, cash) ->
            assertEquals(cash, ChainAddress.parse(Chain.BCH, legacy, allowLegacy = true).text)
            assertThrows(IllegalArgumentException::class.java) { ChainAddress.parse(Chain.BCH, legacy) }
            val parsed = ChainAddress.parse(Chain.BCH, cash)
            assertEquals(cash, parsed.text)
            assertArrayEquals(ChainAddress.parse(Chain.BCH, legacy, allowLegacy = true).script, parsed.script)
            assertEquals(cash, ChainAddress.parse(Chain.BCH, cash.substringAfter(':')).text)
        }
    }

    @Test fun paymentLinksForTheOtherChainAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ChainAddress.parse(Chain.BCH, "bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu") }
        assertThrows(IllegalArgumentException::class.java) { ChainAddress.parse(Chain.BCH, "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu") }
        assertThrows(IllegalArgumentException::class.java) { ChainAddress.parse(Chain.BTC, "bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a") }
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", ChainAddress.parse(Chain.BTC, "bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.1").text)
    }

    @Test fun bitcoinCashHasALaterCheckpoint() {
        assertNull(Chain.BTC.laterCheckpoint)
        assertEquals(700000, Chain.BCH.laterCheckpoint!!.first)
        assertEquals(64, Chain.BCH.laterCheckpoint!!.second.length)
    }

    @Test fun cashAddrRejectsBadChecksumAndMixedCase() {
        val good = "bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a"
        assertThrows(IllegalArgumentException::class.java) { CashAddr.decode(good.dropLast(1) + "b") }
        assertThrows(IllegalArgumentException::class.java) { CashAddr.decode("bitcoincash:Qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a") }
        assertThrows(IllegalArgumentException::class.java) { CashAddr.decode("bchtest:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a") }
    }

    @Test fun bitcoinDerivationMatchesBip84TestVector() {
        // BIP-84: "abandon ... about", m/84'/0'/0'/0/0 and m/84'/0'/0'/1/0
        val account = ChainAccount.fromWords(Chain.BTC, abandon)
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", account.address(0, 0).text)
        assertEquals("bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el", account.address(1, 0).text)
        assertEquals(account.address(0, 3).text, ChainAccount.decode(Chain.BTC, account.encode()).address(0, 3).text)
    }

    @Test fun bitcoinCashUsesItsOwnPathAndCashAddr() {
        val bch = ChainAccount.fromWords(Chain.BCH, abandon).address(0, 0)
        val btc = ChainAccount.fromWords(Chain.BTC, abandon).address(0, 0)
        assertTrue(bch.text.startsWith("bitcoincash:q"))
        assertEquals(25, bch.script.size)
        assertFalse(bch.script.copyOfRange(3, 23).contentEquals(btc.script.copyOfRange(2, 22)))
        assertEquals(bch.text, ChainAddress.parse(Chain.BCH, bch.text).text)
    }

    @Test fun bitcoinAddressParsingAndScripts() {
        val segwit = ChainAddress.parse(Chain.BTC, "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", ChainAddress.fromScript(Chain.BTC, segwit.script))
        val legacy = ChainAddress.parse(Chain.BTC, "1BpEi6DfDAUFd7GtittLSdBeYJvcoaVggu")
        assertEquals("1BpEi6DfDAUFd7GtittLSdBeYJvcoaVggu", ChainAddress.fromScript(Chain.BTC, legacy.script))
        assertThrows(IllegalArgumentException::class.java) { ChainAddress.parse(Chain.BTC, TwistAddress.EXAMPLE_ADDRESS) }
        assertEquals(Chain.BTC, ChainAddress.guess("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"))
        assertEquals(Chain.BCH, ChainAddress.guess("bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a"))
        assertNull(ChainAddress.guess(TwistAddress.EXAMPLE_ADDRESS))
    }

    @Test fun headerHashOfGenesisBlock() {
        val genesis = "0100000000000000000000000000000000000000000000000000000000000000000000003ba3edfd7a7b12b27ac72c3e67768f617fc81bc3888a51323a9fb8aa4b1e5e4a29ab5f49ffff001d1dac2b7c"
        assertEquals(Chain.GENESIS, ChainNetwork.headerHash(genesis))
    }

    @Test fun serverOnTheWrongChainIsRejected() {
        val call: (String, JSONArray) -> Any = { method, _ -> when (method) {
            "server.version" -> JSONArray().put("Fake").put("1.4")
            "server.features" -> JSONObject().put("genesis_hash", Chain.GENESIS)
            "blockchain.block.header" -> "01" + "00".repeat(79)
            else -> error(method) } }
        assertThrows(IllegalArgumentException::class.java) { ChainNetwork.verifyChain(Chain.BTC, call) }
    }

    @Test fun scanFindsUsedAddressesAndStopsAfterGap() {
        val account = ChainAccount.fromWords(Chain.BTC, abandon)
        val used = setOf(account.address(0, 0).electrumHash, account.address(0, 2).electrumHash, account.address(1, 0).electrumHash)
        val call: (String, JSONArray) -> Any = { method, params -> when (method) {
            "blockchain.headers.subscribe" -> JSONObject().put("height", 900000).put("hex", "00".repeat(80))
            "blockchain.scripthash.get_history" -> if (params.getString(0) in used) JSONArray().put(JSONObject().put("tx_hash", "ab".repeat(32)).put("height", 899990)) else JSONArray()
            "blockchain.scripthash.get_balance" -> JSONObject().put("confirmed", 1000).put("unconfirmed", 0)
            else -> throw java.io.IOException("not available in test") } }
        val snapshot = ChainScanner.scan(account, call)
        assertEquals(3000L, snapshot.confirmed)
        assertEquals(3, snapshot.nextReceive)
        assertEquals(1, snapshot.nextChange)
        assertEquals(1, snapshot.history.size)
        assertEquals(11L, snapshot.history.first().confirmations)
    }

    @Test fun handedOutAddressesBeyondTheGapAreStillScanned() {
        // 31st address handed out with "New address" and paid; nothing before it was ever used.
        val account = ChainAccount.fromWords(Chain.BTC, abandon)
        val paid = account.address(0, 30).electrumHash
        val call: (String, JSONArray) -> Any = { method, params -> when (method) {
            "blockchain.headers.subscribe" -> JSONObject().put("height", 900000).put("hex", "00".repeat(80))
            "blockchain.scripthash.get_history" -> if (params.getString(0) == paid) JSONArray().put(JSONObject().put("tx_hash", "cd".repeat(32)).put("height", 899990)) else JSONArray()
            "blockchain.scripthash.get_balance" -> JSONObject().put("confirmed", 5000).put("unconfirmed", 0)
            else -> throw java.io.IOException("not available in test") } }
        assertEquals(0L, ChainScanner.scan(account, call).confirmed)          // plain 20-address look-ahead misses it
        val found = ChainScanner.scan(account, call, issuedReceive = 30)
        assertEquals(5000L, found.confirmed)
        assertEquals(31, found.nextReceive)
    }
}
