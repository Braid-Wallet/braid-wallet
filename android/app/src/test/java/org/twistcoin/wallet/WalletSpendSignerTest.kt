package org.twistcoin.wallet

import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.junit.Test
import org.junit.Assert.*

class WalletSpendSignerTest {
    @Test fun signsWithRecordedPathAndRejectsForeignChangeAndWrongInputPath() {
        val words = WalletEntropy.recoveryWords(ByteArray(32))
        val descriptor = RecoveryDescriptor(8433)
        val owner = WalletDerivation.address(words,8433,0,0)
        val change = WalletDerivation.address(words,8433,1,0)
        val hex = "0100000001" + "00".repeat(32) + "ffffffff020101ffffffff01" +
            "102700000000000016" + owner.scriptHex + "00000000"
        val raw = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val id = Transaction(MainNetParams.get(),raw).txId.toString()
        val claim = OutputClaim(id,0,10_000,1)
        val output = PreviousOutputVerifier.verify(claim,raw,owner,200)
        val recipient = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        val plan = SpendPlanner.plan(listOf(output),200,5_000,2,22)
        val previous = mapOf(id to raw)
        val locations = mapOf((id to 0) to KeyLocation(0,0))
        val signed = WalletSpendSigner.sign(words,descriptor,plan,recipient,0,change,locations,previous,200,2)
        assertArrayEquals(change.script,Transaction(MainNetParams.get(),signed).getOutput(1).scriptBytes)
        assertThrows(IllegalArgumentException::class.java) {
            WalletSpendSigner.sign(words,descriptor,plan,recipient,0,recipient,locations,previous,200,2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WalletSpendSigner.sign(words,descriptor,plan,recipient,0,change,mapOf((id to 0) to KeyLocation(0,1)),previous,200,2)
        }
        assertThrows(IllegalStateException::class.java) {
            WalletSpendSigner.sign(words,descriptor,plan,recipient,0,change,emptyMap(),previous,200,2)
        }
    }
}
