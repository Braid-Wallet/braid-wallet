package org.twistcoin.wallet

import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.Script
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ChainTxDetailsTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun showsWalletOutputsSizeAndFee() {
        val mine = ChainAccount.fromWords(Chain.BTC, List(11) { "abandon" } + "about").address(0, 0)
        val other = ChainAddress.parse(Chain.BTC, "1BpEi6DfDAUFd7GtittLSdBeYJvcoaVggu")
        val previous = Transaction(MainNetParams.get())
        previous.addInput(Sha256Hash.wrap("77".repeat(32)), 0, Script(byteArrayOf(0x51)))
        previous.addOutput(Coin.valueOf(100_000), Script(other.script))
        val spend = Transaction(MainNetParams.get())
        spend.addInput(previous.txId, 0, Script(byteArrayOf(0x51)))
        spend.addOutput(Coin.valueOf(60_000), Script(mine.script))
        spend.addOutput(Coin.valueOf(39_000), Script(other.script))
        val raw = mapOf(previous.txId.toString() to hex(previous.bitcoinSerialize()), spend.txId.toString() to hex(spend.bitcoinSerialize()))
        val call: (String, JSONArray) -> Any = { _, p -> raw.getValue(p.getString(0)) }
        val info = ChainTxDetails.describe(Chain.BTC, spend.txId.toString(), setOf(mine.scriptHex), call)
        assertEquals(60_000L, info.toWallet)
        assertEquals(1, info.walletOutputs)
        assertEquals(2, info.outputs)
        assertEquals(1_000L, info.fee)
        assertTrue(ChainTxDetails.explorerLink(Chain.BTC, "ab".repeat(32)).startsWith("https://mempool.space/tx/"))
    }

    @Test fun historyIgnoresStrangersInputsAndKeepsDatesWhenATransactionCannotBeRead() {
        val mine = ChainAccount.fromWords(Chain.BCH, List(11) { "abandon" } + "about").address(0, 0)
        val other = ChainAddress.parse(Chain.BTC, "1BpEi6DfDAUFd7GtittLSdBeYJvcoaVggu")
        val funding = Transaction(MainNetParams.get())
        funding.addInput(Sha256Hash.wrap("77".repeat(32)), 0, Script(byteArrayOf(0x51)))
        funding.addOutput(Coin.valueOf(100_000), Script(mine.script))
        // Spends our coin together with 300 strangers' coins whose transactions the server never returns.
        val spend = Transaction(MainNetParams.get())
        spend.addInput(funding.txId, 0, Script(byteArrayOf(0x51)))
        repeat(300) { spend.addInput(Sha256Hash.wrap("%064x".format(it + 1)), 0, Script(byteArrayOf(0x51))) }
        spend.addOutput(Coin.valueOf(90_000), Script(other.script))
        val unreadable = "ee".repeat(32)
        val raw = mapOf(funding.txId.toString() to hex(funding.bitcoinSerialize()), spend.txId.toString() to hex(spend.bitcoinSerialize()))
        val header = "00".repeat(68) + "80d1f008" + "00".repeat(8) // block time 0x08f0d180
        var strangerFetches = 0
        val call: (String, JSONArray) -> Any = { method, p -> when (method) {
            "blockchain.block.header" -> header
            else -> raw[p.getString(0)] ?: run { strangerFetches++; error("not available") }
        } }
        val rows = ChainScanner.describe(Chain.BCH, mapOf(mine.scriptHex to mine),
            listOf(unreadable to 900_002L, spend.txId.toString() to 900_001L, funding.txId.toString() to 900_000L), 900_002L, call, 15)
        assertEquals(1, strangerFetches) // only the unreadable transaction itself; no stranger inputs were looked up
        assertNull(rows[0].netWisps); assertEquals(0x08f0d180L, rows[0].timestamp)
        assertEquals(-100_000L, rows[1].netWisps); assertEquals(ChainAddress.fromScript(Chain.BCH, other.script), rows[1].toAddress)
        assertEquals(100_000L, rows[2].netWisps)
    }
}
