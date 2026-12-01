package org.twistcoin.wallet

import org.bitcoinj.core.*
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.ScriptBuilder
import org.junit.Test
import org.junit.Assert.*
import java.math.BigInteger

class LocalTransactionSignerTest {
    @Test fun signsDisposableFixtureAndRejectsWrongKeyAndAlteredReview() {
        val key = ECKey.fromPrivate(BigInteger.valueOf(2))
        val owner = TwistAddress("fixture",ScriptBuilder.createP2WPKHOutputScript(key).program,"Native SegWit")
        val hex = "0100000001" + "00".repeat(32) + "ffffffff020101ffffffff01" +
            "102700000000000016" + owner.scriptHex + "00000000"
        val raw = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val funding = Transaction(MainNetParams.get(),raw)
        val claim = OutputClaim(funding.txId.toString(),0,10_000,1)
        val verified = PreviousOutputVerifier.verify(claim,raw,owner,200)
        val recipient = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        val plan = SpendPlanner.plan(listOf(verified),200,5_000,2,recipient.script.size)
        val previous = mapOf(claim.txid to raw)
        val signed = LocalTransactionSigner.sign(plan,recipient,owner,listOf(key),previous,200,2)
        val transaction = Transaction(MainNetParams.get(),signed)
        assertTrue(transaction.hasWitnesses())
        assertArrayEquals(recipient.script,transaction.getOutput(0).scriptBytes)
        assertArrayEquals(owner.script,transaction.getOutput(1).scriptBytes)
        assertEquals(plan.fee,10_000-transaction.outputSum.value)
        assertTrue(transaction.vsize <= plan.estimatedVbytes)
        transaction.getOutput(0).value = Coin.valueOf(plan.amount+1)
        assertThrows(org.bitcoinj.script.ScriptException::class.java) {
            transaction.getInput(0).scriptSig.correctlySpends(transaction,0,transaction.getInput(0).witness,
                Coin.valueOf(claim.value),ScriptBuilder.createP2WPKHOutputScript(key),org.bitcoinj.script.Script.ALL_VERIFY_FLAGS)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalTransactionSigner.sign(plan,recipient,owner,listOf(ECKey.fromPrivate(BigInteger.valueOf(3))),previous,200,2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalTransactionSigner.sign(plan.copy(fee=plan.fee+1),recipient,owner,listOf(key),previous,200,2)
        }
        assertThrows(IllegalStateException::class.java) {
            LocalTransactionSigner.sign(plan,recipient,owner,listOf(key),emptyMap(),200,2)
        }
    }
}
