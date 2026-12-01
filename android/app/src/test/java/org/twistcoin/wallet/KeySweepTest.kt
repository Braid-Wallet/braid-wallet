package org.twistcoin.wallet

import org.bitcoinj.core.Base58
import org.bitcoinj.core.Coin
import org.bitcoinj.core.ECKey
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.Utils
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.Script
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

/** Sweep of a paper-wallet key, using disposable keys only. */
class KeySweepTest {
    private fun wif(secret: ByteArray, compressed: Boolean) = Base58.encodeChecked(0x80, if (compressed) secret + byteArrayOf(1) else secret)
    private val secret = Sha256Hash.hash("braid sweep test key".toByteArray())

    @Test fun parsesWellKnownUncompressedWif() {
        // The long-standing Bitcoin wiki WIF example.
        SweepKey.parse("5HueCGU8rMjxEXxiPuD5BDku4MkFqeZyd4dZ1jvhTVqvbTLvyTJ").use { key ->
            assertFalse(key.compressed)
            assertEquals("1GAehh7TsJAHuUAeKZcXf5CnwuGuGgyX2S", key.sources(Chain.BTC).single().address.text)
            assertEquals(181L, key.sources(Chain.BCH).single().inputVbytes)
        }
    }

    @Test fun compressedKeyChecksLegacyAndSegwitOnBitcoin() {
        SweepKey.parse(wif(secret, true)).use { key ->
            val btc = key.sources(Chain.BTC)
            assertEquals(listOf(SweepScript.P2PKH, SweepScript.P2WPKH), btc.map { it.script })
            val ec = ECKey.fromPrivate(secret, true)
            assertEquals(Base58.encodeChecked(0, Utils.sha256hash160(ec.pubKey)), btc[0].address.text)
            assertEquals(ChainAddress.fromPublicKey(Chain.BTC, ec.pubKey).text, btc[1].address.text)
            assertTrue(key.sources(Chain.BCH).single().address.text.startsWith("bitcoincash:q"))
        }
    }

    @Test fun wrongKindsOfKeyAreExplained() {
        val twist = Base58.encodeChecked(ImportedPrivateKey.WIF_VERSION, secret + byteArrayOf(1))
        val e1 = assertThrows(IllegalArgumentException::class.java) { SweepKey.parse(twist) }
        assertTrue(e1.message!!.contains("TwistCoin"))
        val e2 = assertThrows(IllegalArgumentException::class.java) { ImportedPrivateKey.parse(wif(secret, true)) }
        assertTrue(e2.message!!.contains("Sweep"))
        assertThrows(IllegalArgumentException::class.java) { SweepKey.parse(wif(secret, true).dropLast(1) + "x") }
    }

    private fun fund(vararg outputs: Pair<ByteArray, Long>): Pair<String, ByteArray> {
        val tx = Transaction(MainNetParams.get())
        tx.addInput(Sha256Hash.wrap("33".repeat(32)), 0, Script(byteArrayOf(0x51)))
        outputs.forEach { (script, value) -> tx.addOutput(Coin.valueOf(value), Script(script)) }
        return tx.txId.toString() to tx.bitcoinSerialize()
    }

    @Test fun bitcoinSweepSignsLegacyAndSegwitInputsTogether() {
        SweepKey.parse(wif(secret, true)).use { key ->
            val (legacy, segwit) = key.sources(Chain.BTC)
            val (txid, raw) = fund(legacy.address.script to 40_000L, segwit.address.script to 60_000L)
            val coins = listOf(SweepCoin(PreviousOutputVerifier.verify(OutputClaim(txid, 0, 40_000, 900), raw, legacy.address, 1000), legacy),
                SweepCoin(PreviousOutputVerifier.verify(OutputClaim(txid, 1, 60_000, 900), raw, segwit.address, 1000), segwit))
            val destination = ChainAccount.fromWords(Chain.BTC, List(11) { "abandon" } + "about").address(0, 0)
            val plan = KeySweep.plan(SweepFound(Chain.BTC, coins, 100_000, 0, 1000), destination, 3, 0)
            assertEquals(100_000L, plan.amount + plan.fee)
            val signed = key.withKey { KeySweep.sign(plan, it, mapOf(txid to raw)) }
            val tx = Transaction(MainNetParams.get(), signed)
            assertEquals(1, tx.outputs.size)
            assertEquals(plan.amount, tx.getOutput(0).value.value)
            assertArrayEquals(destination.script, tx.getOutput(0).scriptBytes)
            assertTrue(tx.hasWitnesses())
        }
    }

    @Test fun bitcoinCashSweepOfUncompressedKey() {
        SweepKey.parse(wif(secret, false)).use { key ->
            val source = key.sources(Chain.BCH).single()
            val (txid, raw) = fund(source.address.script to 250_000L)
            val coin = SweepCoin(PreviousOutputVerifier.verify(OutputClaim(txid, 0, 250_000, 900), raw, source.address, 1000), source)
            val destination = ChainAccount.fromWords(Chain.BCH, List(11) { "abandon" } + "about").address(0, 0)
            val plan = KeySweep.plan(SweepFound(Chain.BCH, listOf(coin), 250_000, 0, 1000), destination, 1, 0)
            val signed = key.withKey { KeySweep.sign(plan, it, mapOf(txid to raw)) }
            val tx = Transaction(MainNetParams.get(), signed)
            assertFalse(tx.hasWitnesses())
            assertEquals(0x41.toByte(), tx.getInput(0).scriptSig.chunks[0].data!!.last())
            assertEquals(65, tx.getInput(0).scriptSig.chunks[1].data!!.size)
            assertTrue(signed.size <= plan.estimatedVbytes)
        }
    }

    @Test fun tooSmallToSweepIsRefused() {
        SweepKey.parse(wif(secret, true)).use { key ->
            val source = key.sources(Chain.BCH).single()
            val (txid, raw) = fund(source.address.script to 700L)
            val coin = SweepCoin(PreviousOutputVerifier.verify(OutputClaim(txid, 0, 700, 900), raw, source.address, 1000), source)
            val destination = ChainAccount.fromWords(Chain.BCH, List(11) { "abandon" } + "about").address(0, 0)
            assertThrows(IllegalArgumentException::class.java) { KeySweep.plan(SweepFound(Chain.BCH, listOf(coin), 700, 0, 1000), destination, 1, 0) }
        }
    }

    @Test fun findReportsConfirmedAndWaitingAmounts() {
        SweepKey.parse(wif(secret, true)).use { key ->
            val source = key.sources(Chain.BCH).single()
            val (txid, raw) = fund(source.address.script to 5_000L)
            val hex = raw.joinToString("") { "%02x".format(it.toInt() and 255) }
            val call: (String, JSONArray) -> Any = { method, _ -> when (method) {
                "blockchain.headers.subscribe" -> org.json.JSONObject().put("height", 1000).put("hex", "00".repeat(80))
                "blockchain.scripthash.listunspent" -> JSONArray().put(org.json.JSONObject().put("tx_hash", txid).put("tx_pos", 0).put("value", 5_000).put("height", 990))
                "blockchain.transaction.get" -> hex
                "blockchain.scripthash.get_balance" -> org.json.JSONObject().put("confirmed", 5_000).put("unconfirmed", 1_234)
                else -> error(method) } }
            val found = KeySweep.find(Chain.BCH, listOf(source), call)
            assertEquals(5_000L, found.confirmed)
            assertEquals(1_234L, found.unconfirmed)
            assertEquals(1, found.coins.size)
        }
    }

    @Test fun paymentLinksAndSendEverything() {
        val link = parsePaymentLink("bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.001&label=x")!!
        assertEquals(Chain.BTC, link.chain); assertEquals("0.001", link.amount)
        val cash = parsePaymentLink("bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a")!!
        assertEquals(Chain.BCH, cash.chain); assertNull(cash.amount)
        assertNull(parsePaymentLink(TwistAddress.EXAMPLE_ADDRESS))
        assertNull(parsePaymentLink("bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=abc")!!.amount)

        val account = ChainAccount.fromWords(Chain.BCH, List(11) { "abandon" } + "about")
        val owner = account.address(0, 0)
        val (txid, raw) = fund(owner.script to 30_000L, owner.script to 20_000L)
        val coins = listOf(PreviousOutputVerifier.verify(OutputClaim(txid, 0, 30_000, 900), raw, owner, 1000),
            PreviousOutputVerifier.verify(OutputClaim(txid, 1, 20_000, 900), raw, owner, 1000))
        val max = ChainSpend.maxSendable(coins, 1000, 1, 25, 149)
        val plan = SpendPlanner.plan(coins, 1000, max, 1, 25, inputVbytes = 149, changeScriptBytes = 25)
        assertEquals(0L, plan.change)
        assertEquals(50_000L, plan.amount + plan.fee)
        assertEquals(2, plan.inputs.size)
    }

    @Test fun sendEverythingWithManyCoinsSkipsTinyOnes() {
        val owner = ChainAccount.fromWords(Chain.BCH, List(11) { "abandon" } + "about").address(0, 0)
        val values = listOf(100_000_000L) + List(149) { 300L } + List(120) { 50_000L }
        val tx = Transaction(MainNetParams.get())
        tx.addInput(Sha256Hash.wrap("44".repeat(32)), 0, Script(byteArrayOf(0x51)))
        values.forEach { tx.addOutput(Coin.valueOf(it), Script(owner.script)) }
        val raw = tx.bitcoinSerialize(); val id = tx.txId.toString()
        val coins = values.indices.map { PreviousOutputVerifier.verify(OutputClaim(id, it, values[it], 900), raw, owner, 1000) }
        val plan = ChainSpend.sendAllPlan(coins, 1000, 10, 25, 149, 25)
        assertEquals(121, plan.inputs.size)
        assertTrue(plan.inputs.none { it.claim.value == 300L })
        assertEquals(0L, plan.change)
        // The signer re-plans from the chosen inputs and must get the identical plan.
        assertEquals(plan, SpendPlanner.plan(plan.inputs, 1000, plan.amount, 10, 25, inputVbytes = 149, changeScriptBytes = 25))
    }

    @Test fun onlyClearNodeRefusalsCountAsNotSent() {
        assertTrue(ChainSpend.definiteRefusal("min relay fee not met, 100 < 226"))
        assertTrue(ChainSpend.definiteRefusal("bad-txns-inputs-missingorspent"))
        assertFalse(ChainSpend.definiteRefusal("txn-already-in-mempool"))
        assertFalse(ChainSpend.definiteRefusal("server busy, try again"))
        assertFalse(ChainSpend.definiteRefusal(""))
    }

    @Test fun moneyAmountsConvertToCoinRoundedDown() {
        assertEquals(769L, fiatToSats("0.50", 65_000.0))        // 50p of Bitcoin at £65,000
        assertEquals(769L, fiatToSats("0,50", 65_000.0))        // comma as decimal point
        assertEquals(210_084L, fiatToSats("0.50", 238.0))       // 50p of Bitcoin Cash at £238
        assertEquals(100_000_000L, fiatToSats("65000", 65_000.0))
        assertEquals("0.49", satsToFiatText(769, 65_000.0))
        assertEquals("0.00000769", satsToCoinText(769))
        assertThrows(IllegalArgumentException::class.java) { fiatToSats("0.505", 65_000.0) }
        assertThrows(IllegalArgumentException::class.java) { fiatToSats("0.00", 65_000.0) }
        assertThrows(IllegalArgumentException::class.java) { fiatToSats("abc", 65_000.0) }
    }
}
