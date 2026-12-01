package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test
import org.bitcoinj.core.Base58

class ScannedAddressTest {
    @Test fun acceptsAndCanonicalizesPublicAddresses() {
        assertEquals(TwistAddress.EXAMPLE_ADDRESS, scannedAddress(TwistAddress.EXAMPLE_ADDRESS.uppercase()))
        val legacy = Base58.encodeChecked(65, ByteArray(20))
        assertEquals(legacy, scannedAddress(legacy))
    }
    @Test fun rejectsPrivateKeysWrongChainsAndNonAddressPayloads() {
        listOf(Base58.encodeChecked(193, ByteArray(32)), Base58.encodeChecked(0, ByteArray(20)),
            "bitcoin:${TwistAddress.EXAMPLE_ADDRESS}", "https://example.com", "word ".repeat(24),
            TwistAddress.EXAMPLE_ADDRESS.dropLast(1) + "x", "x".repeat(10_000)).forEach {
            assertNull(scannedAddress(it))
        }
    }
}
