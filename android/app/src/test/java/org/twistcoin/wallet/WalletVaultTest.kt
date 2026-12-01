package org.twistcoin.wallet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import javax.crypto.KeyGenerator
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26,35])
class WalletVaultTest {
    @Test fun overlappingCreationAcrossInstancesPreservesExactlyOneWallet() {
        val key=key()
        val ready=java.util.concurrent.CountDownLatch(2)
        val start=java.util.concurrent.CountDownLatch(1)
        val executor=java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val attempts=listOf(7,9).map { value -> executor.submit<Int> {
                val vault=WalletVault(context) { key }
                ready.countDown(); check(start.await(5,java.util.concurrent.TimeUnit.SECONDS))
                try { vault.createWallet(ByteArray(32) { value.toByte() },RecoveryDescriptor(8433)); value }
                catch(error: IllegalStateException) { -1 }
            } }
            assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS)); start.countDown()
            val results=attempts.map { it.get(10,java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1,results.count { it >= 0 })
            val winner=results.single { it >= 0 }
            WalletVault(context) { key }.unlockWallet().use { assertArrayEquals(ByteArray(32) { winner.toByte() },it.entropy) }
        } finally { start.countDown(); executor.shutdownNow() }
    }
    private lateinit var context: Context
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        listOf("wallet-v1.vault","wallet-v1.vault.bak","wallet-v1.vault.new").forEach { File(context.noBackupFilesDir,it).delete() }
    }
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    @Test fun reopeningRestoresBackupAndClosingClearsUnlockedEntropy() {
        val key = key()
        WalletVault(context) { key }.createWallet(ByteArray(32),RecoveryDescriptor(8433))
        val reopened = WalletVault(context) { key }.unlockWallet()
        assertEquals("art",WalletEntropy.recoveryWords(reopened.entropy).last())
        assertEquals("m/84'/8433'/0'",reopened.descriptor.accountPath)
        reopened.close()
        assertTrue(reopened.entropy.all { it == 0.toByte() })
        WalletVault(context) { key }.unlockWallet().use {
            assertEquals("art",WalletEntropy.recoveryWords(it.entropy).last())
        }
    }
    @Test fun walletMetadataAndEntropyPersistTogether() {
        val key = key()
        val vault = WalletVault(context) { key }
        val entropy = ByteArray(32) { 9 }
        val descriptor = RecoveryDescriptor(123456)
        vault.createWallet(entropy,descriptor)
        vault.unlockWallet().use { unlocked ->
            assertArrayEquals(entropy,unlocked.entropy)
            assertEquals(descriptor,unlocked.descriptor)
        }
        assertThrows(IllegalStateException::class.java) { vault.createWallet(entropy,descriptor) }
        val file = File(context.noBackupFilesDir,"wallet-v1.vault")
        val changed = file.readBytes().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        file.writeBytes(changed)
        assertThrows(Exception::class.java) { vault.unlockWallet() }
        assertArrayEquals(changed,file.readBytes())
    }
    @Test fun persistsEncryptedAndRefusesReplacement() {
        val key = key()
        val vault = WalletVault(context) { key }
        val entropy = ByteArray(32) { 7 }
        vault.create(entropy)
        assertTrue(vault.exists())
        assertArrayEquals(entropy, vault.unlock())
        assertThrows(IllegalStateException::class.java) { vault.create(ByteArray(32)) }
        assertArrayEquals(entropy,vault.unlock())
        assertEquals(61L,File(context.noBackupFilesDir,"wallet-v1.vault").length())
    }
    @Test fun missingKeyAndCorruptionPreserveOriginalFile() {
        val key = key()
        WalletVault(context) { key }.create(ByteArray(32))
        val file = File(context.noBackupFilesDir,"wallet-v1.vault")
        val original = file.readBytes()
        val unavailable = WalletVault(context) { create -> assertFalse(create); throw IllegalStateException("Unavailable") }
        assertThrows(IllegalStateException::class.java) { unavailable.unlock() }
        assertArrayEquals(original,file.readBytes())
        file.writeBytes(original.copyOf().apply { this[60] = (this[60].toInt() xor 1).toByte() })
        val damaged = file.readBytes()
        assertThrows(Exception::class.java) { WalletVault(context) { key }.unlock() }
        assertArrayEquals(damaged,file.readBytes())
    }
}


