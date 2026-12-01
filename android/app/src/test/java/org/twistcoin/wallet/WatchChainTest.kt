package org.twistcoin.wallet

import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.Script
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Bitcoin and Bitcoin Cash addresses on the Watch tab. */
class WatchChainTest {
    private val btc = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private val bch = "bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a"

    @Test fun recognisesEachCoin() {
        assertNull(WatchAddress.chainOf(TwistAddress.EXAMPLE_ADDRESS))
        assertEquals(Chain.BTC, WatchAddress.chainOf(btc))
        assertEquals(Chain.BTC, WatchAddress.chainOf("1BpEi6DfDAUFd7GtittLSdBeYJvcoaVggu"))
        assertEquals(Chain.BCH, WatchAddress.chainOf(bch))
        assertEquals(bch, WatchAddress.parse(bch.substringAfter(':')).text)
        assertEquals("BCH", WatchAddress.unit(bch)); assertEquals("TWIST", WatchAddress.unit(TwistAddress.EXAMPLE_ADDRESS))
        assertThrows(IllegalArgumentException::class.java) { WatchAddress.parse("hello") }
        assertEquals(btc, scannedWatchAddress("bitcoin:$btc?amount=1"))
    }

    @Test fun watchListKeepsAllThreeCoinsAcrossSaveAndLoad() {
        var list = WatchList.upsert(emptyList(), TwistAddress.EXAMPLE_ADDRESS, "Miner")
        list = WatchList.upsert(list, btc, "Cold BTC")
        list = WatchList.upsert(list, bch.substringAfter(':'), "Old BCH")
        val restored = WatchList.decode(WatchList.encode(list))
        assertEquals(listOf(TwistAddress.EXAMPLE_ADDRESS, btc, bch), restored.map { it.address })
    }

    @Test fun chainWatchBuildsAPageWithBalanceAndHistory() {
        val address = WatchAddress.parse(btc)
        val funding = Transaction(MainNetParams.get())
        funding.addInput(Sha256Hash.wrap("55".repeat(32)), 0, Script(byteArrayOf(0x51)))
        funding.addOutput(Coin.valueOf(70_000), Script(address.script))
        val prev = Transaction(MainNetParams.get())
        prev.addOutput(Coin.valueOf(1), Script(byteArrayOf(0x51)))
        val hex = funding.bitcoinSerialize().joinToString("") { "%02x".format(it.toInt() and 255) }
        val id = funding.txId.toString()
        val prevHex = "01000000" + "01" + "00".repeat(32) + "ffffffff" + "01" + "51" + "ffffffff" + "01" + "e803000000000000" + "01" + "51" + "00000000"
        val call: (String, JSONArray) -> Any = { method, params -> when (method) {
            "blockchain.headers.subscribe" -> JSONObject().put("height", 900000).put("hex", "00".repeat(80))
            "blockchain.scripthash.get_balance" -> JSONObject().put("confirmed", 70_000).put("unconfirmed", 0)
            "blockchain.scripthash.get_history" -> JSONArray().put(JSONObject().put("tx_hash", id).put("height", 899990))
            "blockchain.transaction.get" -> if (params.getString(0) == id) hex else prevHex
            "blockchain.block.header" -> "00".repeat(80)
            else -> error(method) } }
        val snap = ChainWatch.snapshot(Chain.BTC, address, 0, call)
        assertEquals(70_000L, snap.confirmedWisps)
        assertEquals(1L, snap.txCount)
        assertEquals(id, snap.history.single().txid)
        assertEquals(11L, snap.history.single().confirmations)
        // Saved snapshots of Bitcoin addresses survive a restart.
        assertEquals(btc, SnapshotStore.decode(SnapshotStore.encode(mapOf(btc to snap)))[btc]?.address?.text)
    }

    @Test fun plainOldStyleAddressFromAnExplorerQrIsBitcoin() {
        // mempool.space and paper-wallet QR codes often hold just the address, with no "bitcoin:" in front.
        val legacy = "1BpEi6DfDAUFd7GtittLSdBeYJvcoaVggu"
        assertEquals(legacy, scannedWatchAddress(legacy))
        assertEquals(legacy, scannedWatchAddress("bitcoin:$legacy"))
        assertEquals(Chain.BTC, ChainAddress.guess(legacy))
        assertEquals(Chain.BTC, parsePaymentLink(legacy)!!.chain)
        assertNull(ChainAddress.guess(TwistAddress.EXAMPLE_ADDRESS))
        assertNull(scannedWatchAddress("hello"))
    }

    @Test fun smallBitcoinBalancesAreNotRoundedAway() {
        assertEquals("0.0002322 BTC", formatWatchAmount(btc, 23_220))
        assertEquals("15,704.99 TWIST", formatWatchAmount(TwistAddress.EXAMPLE_ADDRESS, 1_570_499_999_999))
    }
}
