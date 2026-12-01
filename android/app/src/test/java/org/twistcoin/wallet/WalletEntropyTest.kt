package org.twistcoin.wallet

import org.junit.Test
import org.junit.Assert.*

class WalletEntropyTest {
    @Test fun standardPublicVectorAndRecoveryRoundTrip() {
        // Published BIP39 zero-entropy vector; never use this fixture for funds.
        val words = WalletEntropy.recoveryWords(ByteArray(32))
        assertEquals(List(23) { "abandon" } + "art", words)
        assertArrayEquals(ByteArray(32), WalletEntropy.restoreEntropy(words))
    }
    @Test fun textRestoreNormalizesWhitespaceButRejectsInvalidAndOversizedInput() {
        val text = (List(23) { "ABANDON" } + "ART").joinToString(" \n ")
        assertArrayEquals(ByteArray(32),WalletEntropy.restoreText(text))
        assertThrows(Exception::class.java) { WalletEntropy.restoreText("incorrect words") }
        assertThrows(Exception::class.java) { WalletEntropy.restoreText("a".repeat(4097)) }
    }
    @Test fun rejectsInvalidRecoveryChecksumAndLength() {
        assertThrows(Exception::class.java) { WalletEntropy.restoreEntropy(List(24) { "abandon" }) }
        assertThrows(Exception::class.java) { WalletEntropy.restoreEntropy(List(12) { "abandon" }) }
        assertThrows(Exception::class.java) { WalletEntropy.recoveryWords(ByteArray(16)) }
    }
    @Test fun generatorProducesSeparate256BitEntropyAndRecoverableWords() {
        val first = WalletEntropy.generate()
        val second = WalletEntropy.generate()
        assertEquals(32, first.size)
        assertFalse(first.contentEquals(second))
        assertArrayEquals(first, WalletEntropy.restoreEntropy(WalletEntropy.recoveryWords(first)))
        first.fill(0); second.fill(0)
    }
}

