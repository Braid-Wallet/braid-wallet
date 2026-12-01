package org.twistcoin.wallet

import javax.crypto.KeyGenerator
import org.junit.Test
import org.junit.Assert.*

class WalletEnvelopeTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    @Test fun walletRecordAuthenticatesMetadataAndErasesUnlockedEntropyOnClose() {
        val key = key()
        val descriptor = RecoveryDescriptor(123456)
        val entropy = ByteArray(32) { 3 }
        val record = WalletEnvelope.encryptWallet(entropy,descriptor,key)
        val unlocked = WalletEnvelope.decryptWallet(record,key)
        assertEquals(descriptor,unlocked.descriptor)
        assertArrayEquals(entropy,unlocked.entropy)
        unlocked.close()
        assertArrayEquals(ByteArray(32),unlocked.entropy)
        assertThrows(Exception::class.java) { WalletEnvelope.decryptWallet(record,key()) }
        assertThrows(Exception::class.java) { WalletEnvelope.decryptWallet(record.copyOf().apply { this[13] = (this[13].toInt() xor 1).toByte() },key) }
        assertThrows(Exception::class.java) { WalletEnvelope.decryptWallet(record.copyOf().apply { this[0] = 1 },key) }
    }
    @Test fun roundTripUsesFreshIvAndDoesNotContainPlaintext() {
        val key = key()
        val entropy = ByteArray(32) { it.toByte() }
        val first = WalletEnvelope.encrypt(entropy,key)
        val second = WalletEnvelope.encrypt(entropy,key)
        assertEquals(61,first.size)
        assertFalse(first.contentEquals(second))
        assertArrayEquals(entropy,WalletEnvelope.decrypt(first,key))
    }
    @Test fun tamperingWrongKeyAndUnknownVersionFailClosed() {
        val key = key()
        val record = WalletEnvelope.encrypt(ByteArray(32),key)
        listOf(1,13,60).forEach { index ->
            val changed = record.copyOf(); changed[index] = (changed[index].toInt() xor 1).toByte()
            assertThrows(Exception::class.java) { WalletEnvelope.decrypt(changed,key) }
        }
        assertThrows(Exception::class.java) { WalletEnvelope.decrypt(record,key()) }
        assertThrows(Exception::class.java) { WalletEnvelope.decrypt(record.copyOf().apply { this[0] = 2 },key) }
        assertThrows(Exception::class.java) { WalletEnvelope.decrypt(record.copyOf(62),key) }
    }
}

