package org.twistcoin.wallet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.bitcoinj.core.Base58
import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.Script
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator

/** Bitcoin / Bitcoin Cash keys kept in the app ("imported"), with disposable keys only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [AtomicFileRenameShadow::class])
class ChainKeysTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val lock = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val secret = Sha256Hash.hash("braid imported key test".toByteArray())
    private fun wif(compressed: Boolean) = Base58.encodeChecked(0x80, if (compressed) secret + byteArrayOf(1) else secret)
    private val btcDestination = ChainAccount.fromWords(Chain.BTC, List(11) { "abandon" } + "about").address(0, 0)

    @Test fun keyIsSavedEncryptedListedUnlockedAndRemoved() {
        val vault = ChainKeyVault(context) { lock }
        SweepKey.parse(wif(true)).use { key ->
            val entry = vault.import(key, "Paper 2013")
            assertEquals(listOf(entry), ChainKeyVault(context) { lock }.entries())
            assertEquals("Paper 2013", entry.name)
            // The saved file never contains the secret in the clear.
            val file = java.io.File(context.noBackupFilesDir, "chain-keys/${entry.id}.ckey").readBytes()
            assertFalse(java.util.Collections.indexOfSubList(file.toList(), secret.toList()) >= 0)
            ChainKeyVault(context) { lock }.unlock(entry).use { assertArrayEquals(key.hash160(), it.hash160()) }
            assertThrows(IllegalArgumentException::class.java) { vault.import(key, "Again") }
            assertEquals(key.sources(Chain.BTC).map { it.address.text }, entry.sources(Chain.BTC).map { it.address.text })
            vault.remove(entry)
            assertTrue(vault.entries().isEmpty())
        }
    }

    private fun fund(vararg outputs: Pair<ByteArray, Long>): Pair<String, ByteArray> {
        val tx = Transaction(MainNetParams.get())
        tx.addInput(Sha256Hash.wrap("66".repeat(32)), 0, Script(byteArrayOf(0x51)))
        outputs.forEach { (script, value) -> tx.addOutput(Coin.valueOf(value), Script(script)) }
        return tx.txId.toString() to tx.bitcoinSerialize()
    }

    @Test fun bitcoinPaymentFromImportedKeyReturnsChangeToTheKey() {
        SweepKey.parse(wif(true)).use { key ->
            val entry = ChainKeyEntry(org.bitcoinj.core.Utils.HEX.encode(key.hash160()), true, "Paper")
            val (legacy, segwit) = entry.sources(Chain.BTC)
            val (txid, raw) = fund(legacy.address.script to 40_000L, segwit.address.script to 60_000L)
            val coins = listOf(SweepCoin(PreviousOutputVerifier.verify(OutputClaim(txid, 0, 40_000, 900), raw, legacy.address, 1000), legacy),
                SweepCoin(PreviousOutputVerifier.verify(OutputClaim(txid, 1, 60_000, 900), raw, segwit.address, 1000), segwit))
            val plan = ImportedChainSpend.plan(SweepFound(Chain.BTC, coins, 100_000, 0, 1000), entry, btcDestination, 30_000, 2, 0)
            assertEquals(1, plan.coins.size)                 // the larger coin alone covers it
            assertEquals(legacy.address.text, plan.changeAddress.text)   // the printed paper-wallet address
            assertEquals(60_000L, plan.amount + plan.change + plan.fee)
            val signed = key.withKey { KeySweep.signOutputs(Chain.BTC, plan.coins, plan.outputs, plan.fee, plan.estimatedVbytes, plan.rate, plan.tip, it, mapOf(txid to raw)) }
            val tx = Transaction(MainNetParams.get(), signed)
            assertEquals(2, tx.outputs.size)
            assertEquals(30_000L, tx.getOutput(0).value.value)
            assertArrayEquals(legacy.address.script, tx.getOutput(1).scriptBytes)

            val all = ImportedChainSpend.plan(SweepFound(Chain.BTC, coins, 100_000, 0, 1000), entry, btcDestination, null, 2, 0)
            assertEquals(0L, all.change); assertEquals(2, all.coins.size); assertEquals(100_000L, all.amount + all.fee)
            key.withKey { KeySweep.signOutputs(Chain.BTC, all.coins, all.outputs, all.fee, all.estimatedVbytes, all.rate, all.tip, it, mapOf(txid to raw)) }

            assertThrows(IllegalStateException::class.java) { ImportedChainSpend.plan(SweepFound(Chain.BTC, coins, 100_000, 0, 1000), entry, btcDestination, 99_990, 2, 0) }
        }
    }

    @Test fun bitcoinCashPaymentFromUncompressedImportedKey() {
        SweepKey.parse(wif(false)).use { key ->
            val entry = ChainKeyEntry(org.bitcoinj.core.Utils.HEX.encode(key.hash160()), false, "Old paper")
            val source = entry.sources(Chain.BCH).single()
            val (txid, raw) = fund(source.address.script to 500_000L)
            val coin = SweepCoin(PreviousOutputVerifier.verify(OutputClaim(txid, 0, 500_000, 900), raw, source.address, 1000), source)
            val to = ChainAddress.parse(Chain.BCH, "bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a")
            val plan = ImportedChainSpend.plan(SweepFound(Chain.BCH, listOf(coin), 500_000, 0, 1000), entry, to, 100_000, 1, 0)
            assertEquals(source.address.text, plan.changeAddress.text)
            val signed = key.withKey { KeySweep.signOutputs(Chain.BCH, plan.coins, plan.outputs, plan.fee, plan.estimatedVbytes, plan.rate, plan.tip, it, mapOf(txid to raw)) }
            val tx = Transaction(MainNetParams.get(), signed)
            assertFalse(tx.hasWitnesses())
            assertEquals(listOf(100_000L, plan.change), tx.outputs.map { it.value.value })
        }
    }
}
