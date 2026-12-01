package org.twistcoin.wallet

import org.bitcoinj.core.Bech32
import org.junit.Test
import org.junit.Assert.*

class WalletDerivationTest {
    @Test fun publicOnlyAccountMatchesPrivateDerivationForBothBranches() {
        val phrase=WalletEntropy.recoveryWords(ByteArray(32))
        val account=WalletDerivation.publicAccount(phrase,8433)
        for(branch in 0..1) for(index in listOf(0,1,19)) {
            assertEquals(WalletDerivation.address(phrase,8433,branch,index).text,account.address(branch,index).text)
        }
        assertEquals(WalletDerivation.address(phrase,8433,0,0).electrumHash,account.walletId)
    }
    // Public BIP84 test fixture only. This is not a funded wallet.
    private val words = List(11) { "abandon" } + "about"
    @Test fun publishedReceivingAndChangeVectorsMatchBeforeTwistEncoding() {
        val vectors = listOf(
            Triple(0,0,"bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"),
            Triple(0,1,"bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"),
            Triple(1,0,"bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el"))
        vectors.forEach { (change,index,bitcoin) ->
            val expected = Bech32.encode(Bech32.Encoding.BECH32,"tw",Bech32.decode(bitcoin).data)
            assertEquals(expected,WalletDerivation.address(words,0,change,index).text)
        }
        assertEquals("0330d54fd0dd420a6e5f8d3624f5f3482cae350f79d5f0753bf5beef9c2d91af3c",
            WalletDerivation.publicKey(words,0,0,0).joinToString("") { "%02x".format(it.toInt() and 255) })
    }
    @Test fun rejectsBadPathsAndBadMnemonic() {
        assertThrows(Exception::class.java) { WalletDerivation.address(words,-1,0,0) }
        assertThrows(Exception::class.java) { WalletDerivation.address(words,0,2,0) }
        assertThrows(Exception::class.java) { WalletDerivation.address(words,0,0,-1) }
        assertThrows(Exception::class.java) { WalletDerivation.address(List(12) { "abandon" },0,0,0) }
    }
}
