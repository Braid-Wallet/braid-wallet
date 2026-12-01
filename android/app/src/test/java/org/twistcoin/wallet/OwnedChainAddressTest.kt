package org.twistcoin.wallet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Watch list marks this wallet's own Bitcoin / Bitcoin Cash addresses as "In My wallet". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class OwnedChainAddressTest {
    @Test fun walletBitcoinAndBitcoinCashAddressesCountAsOwned() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val words = List(11) { "abandon" } + "about"
        assertTrue(ownedChainAddresses(context).isEmpty())
        ChainAccountStore(context).saveFromWords(words)
        val owned = ownedAddressSet(context)
        assertTrue("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu" in owned)
        assertTrue(ChainAccount.fromWords(Chain.BTC, words).address(0, 19).text in owned)
        assertTrue(ChainAccount.fromWords(Chain.BCH, words).address(0, 0).text in owned)
        assertFalse("1BpEi6DfDAUFd7GtittLSdBeYJvcoaVggu" in owned)
    }
}
