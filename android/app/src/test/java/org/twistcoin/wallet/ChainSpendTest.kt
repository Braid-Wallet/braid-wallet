package org.twistcoin.wallet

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

class ChainSpendTest {
    private val abandon = List(11) { "abandon" } + "about"
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** Four ordinary mainnet Bitcoin Cash transactions: our digest must verify the signatures the network accepted. */
    @Test fun bchDigestVerifiesRealNetworkSignatures() {
        val samples = JSONArray(javaClass.getResourceAsStream("/bch-sample.json")!!.bufferedReader().use { it.readText() })
        assertEquals(4, samples.length())
        for (i in 0 until samples.length()) {
            val sample = samples.getJSONObject(i)
            val tx = Transaction(MainNetParams.get(), hex(sample.getString("raw")))
            assertEquals(sample.getString("txid"), tx.txId.toString())
            val input = tx.getInput(0)
            val previous = Transaction(MainNetParams.get(), hex(sample.getString("prevRaw")))
            assertEquals(input.outpoint.hash, previous.txId)
            val spent = previous.getOutput(input.outpoint.index)
            val chunks = input.scriptSig.chunks
            val sig = chunks[0].data!!; val pub = chunks[1].data!!
            assertEquals(BchSigner.SIGHASH_ALL_FORKID, sig.last())
            val digest = BchSigner.digest(tx, 0, spent.scriptBytes, spent.value.value)
            assertTrue("sample $i", ECKey.verify(digest.bytes, ECKey.ECDSASignature.decodeFromDER(sig.copyOf(sig.size - 1)), pub))
        }
    }

    private fun funding(script: ByteArray, value: Long): Pair<String, ByteArray> {
        val tx = Transaction(MainNetParams.get())
        tx.addInput(Sha256Hash.wrap("11".repeat(32)), 0, Script(byteArrayOf(0x51)))
        tx.addOutput(Coin.valueOf(value), Script(script))
        val raw = tx.bitcoinSerialize()
        return tx.txId.toString() to raw
    }

    @Test fun bchSendSignsAndVerifiesWithDisposableKey() {
        val account = ChainAccount.fromWords(Chain.BCH, abandon)
        val owner = account.address(0, 0)
        val (txid, raw) = funding(owner.script, 50_000)
        val verified = PreviousOutputVerifier.verify(OutputClaim(txid, 0, 50_000, 900), raw, owner, 1000)
        val recipient = ChainAddress.parse(Chain.BCH, "bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a")
        val plan = SpendPlanner.plan(listOf(verified), 1000, 20_000, 1, recipient.script.size, inputVbytes = 149, changeScriptBytes = 25)
        val change = account.address(1, 0)
        val key = ChainAccount.withSigningKey(Chain.BCH, abandon, 0, 0) { ECKey.fromPrivate(it.privKeyBytes, true) }
        assertArrayEquals(owner.script, ChainAddress.p2pkh(Utils.sha256hash160(key.pubKey)))
        val signed = BchSigner.sign(plan, recipient, change, listOf(key), mapOf(txid to raw), 1000, 1)
        val tx = Transaction(MainNetParams.get(), signed)
        assertEquals(20_000L, tx.getOutput(0).value.value)
        assertArrayEquals(recipient.script, tx.getOutput(0).scriptBytes)
        assertFalse(tx.hasWitnesses())
        assertEquals(0x41.toByte(), tx.getInput(0).scriptSig.chunks[0].data!!.last())
    }

    @Test fun bchSignerRejectsChangedPlan() {
        val account = ChainAccount.fromWords(Chain.BCH, abandon)
        val owner = account.address(0, 0)
        val (txid, raw) = funding(owner.script, 50_000)
        val verified = PreviousOutputVerifier.verify(OutputClaim(txid, 0, 50_000, 900), raw, owner, 1000)
        val recipient = ChainAddress.parse(Chain.BCH, "bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a")
        val plan = SpendPlanner.plan(listOf(verified), 1000, 20_000, 1, recipient.script.size, inputVbytes = 149, changeScriptBytes = 25)
        val key = ChainAccount.withSigningKey(Chain.BCH, abandon, 0, 0) { ECKey.fromPrivate(it.privKeyBytes, true) }
        assertThrows(IllegalArgumentException::class.java) {
            BchSigner.sign(plan.copy(amount = 21_000), recipient, account.address(1, 0), listOf(key), mapOf(txid to raw), 1000, 1)
        }
    }

    @Test fun btcSendSignsWithDisposableKeyAndSpendsCorrectly() {
        val account = ChainAccount.fromWords(Chain.BTC, abandon)
        val owner = account.address(0, 0)
        val (txid, raw) = funding(owner.script, 100_000)
        val verified = PreviousOutputVerifier.verify(OutputClaim(txid, 0, 100_000, 900), raw, owner, 1000)
        val recipient = ChainAddress.parse(Chain.BTC, "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el")
        val plan = SpendPlanner.plan(listOf(verified), 1000, 30_000, 2, recipient.script.size, inputVbytes = 69, changeScriptBytes = 22)
        val key = ChainAccount.withSigningKey(Chain.BTC, abandon, 0, 0) { ECKey.fromPrivate(it.privKeyBytes, true) }
        // LocalTransactionSigner re-plans, re-verifies the previous output and checks the script actually spends.
        val signed = LocalTransactionSigner.sign(plan, recipient, account.address(1, 0), listOf(key), mapOf(txid to raw), 1000, 2)
        val tx = Transaction(MainNetParams.get(), signed)
        assertTrue(tx.hasWitnesses())
        assertEquals(30_000L, tx.getOutput(0).value.value)
    }

    @Test fun cashTokenOutputsAreSkippedNotSpent() {
        val owner = ChainAccount.fromWords(Chain.BCH, abandon).address(0, 0)
        val tx = Transaction(MainNetParams.get())
        tx.addInput(Sha256Hash.wrap("22".repeat(32)), 0, Script(byteArrayOf(0x51)))
        tx.addOutput(org.bitcoinj.core.TransactionOutput(MainNetParams.get(), tx, Coin.valueOf(1000), byteArrayOf(0xef.toByte()) + ByteArray(33) { 7 } + owner.script))
        tx.addOutput(Coin.valueOf(40_000), Script(owner.script))
        val raw = tx.bitcoinSerialize(); val id = tx.txId.toString()
        val rawHex = raw.joinToString("") { "%02x".format(it.toInt() and 255) }
        val call: (String, JSONArray) -> Any = { method, _ -> when (method) {
            "blockchain.headers.subscribe" -> org.json.JSONObject().put("height", 1000).put("hex", "00".repeat(80))
            "blockchain.scripthash.listunspent" -> JSONArray()
                .put(org.json.JSONObject().put("tx_hash", id).put("tx_pos", 0).put("value", 1000).put("height", 990))
                .put(org.json.JSONObject().put("tx_hash", id).put("tx_pos", 1).put("value", 40_000).put("height", 990))
            "blockchain.transaction.get" -> rawHex
            else -> error(method) } }
        val snapshot = ChainSpend.loadSpendable(call, owner)
        assertEquals(1, snapshot.outputs.size)
        assertEquals(40_000L, snapshot.outputs[0].claim.value)
    }

    @Test fun highFeesAreFlagged() {
        val owner = ChainAccount.fromWords(Chain.BCH, abandon).address(0, 0)
        val (txid, raw) = funding(owner.script, 2_000_000)
        val verified = PreviousOutputVerifier.verify(OutputClaim(txid, 0, 2_000_000, 900), raw, owner, 1000)
        val recipient = ChainAddress.parse(Chain.BCH, "bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a")
        fun review(amount: Long, rate: Long) = ChainReview(Chain.BCH, recipient,
            SpendPlanner.plan(listOf(verified), 1000, amount, rate, recipient.script.size, inputVbytes = 149, changeScriptBytes = 25),
            owner, 0, emptyMap(), rate, 1000, 0)
        assertFalse(ChainSpend.feeLooksHigh(review(20_000, 1)))
        assertTrue(ChainSpend.feeLooksHigh(review(1_000, 1)))
        assertTrue(ChainSpend.feeLooksHigh(review(1_000_000, 201)))  // rate alone
    }

    @Test fun feeRatesConvertServerEstimates() {
        val call: (String, JSONArray) -> Any = { _, params -> if (params.getInt(0) == 2) 0.00012 else 0.00003 }
        assertEquals(3L to 12L, ChainSpend.feeRates(Chain.BTC, call))
        val unknown: (String, JSONArray) -> Any = { _, _ -> -1 }
        assertEquals(2L to 4L, ChainSpend.feeRates(Chain.BTC, unknown))
        assertEquals(1L to 2L, ChainSpend.feeRates(Chain.BCH, unknown))
    }
}
