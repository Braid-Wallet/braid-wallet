package org.twistcoin.wallet

import org.junit.Test
import org.junit.Assert.*

class SpendPlanningTest {
    @Test fun excludesPendingInputReservationsFromSelection() {
        val held=output(10_000,id=1)
        val available=output(20_000,id=2)
        val reserved=setOf("${held.claim.txid}:0")
        val plan=SpendPlanner.plan(listOf(held,available),200,5_000,2,22,reserved)
        assertEquals(listOf(available),plan.inputs)
        assertThrows(IllegalStateException::class.java) { SpendPlanner.plan(listOf(held),200,5_000,2,22,reserved) }
    }
    @Test fun previousTransactionMustMatchIdAmountIndexAndOwner() {
        val owner = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        // Disposable synthetic coinbase: one 10,000-wisp P2WPKH output, no funded key.
        val hex = "0100000001" + "00".repeat(32) + "ffffffff020101ffffffff01" +
            "102700000000000016" + owner.scriptHex + "00000000"
        val raw = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val id = digest.digest(digest.digest(raw)).reversedArray().joinToString("") { "%02x".format(it.toInt() and 255) }
        val claim = OutputClaim(id,0,10_000,101)
        assertTrue(PreviousOutputVerifier.verify(claim,raw,owner,200).coinbase)
        assertThrows(IllegalArgumentException::class.java) { PreviousOutputVerifier.verify(claim.copy(value=9999),raw,owner,200) }
        assertThrows(IllegalArgumentException::class.java) { PreviousOutputVerifier.verify(claim.copy(index=1),raw,owner,200) }
        assertThrows(IllegalArgumentException::class.java) { PreviousOutputVerifier.verify(claim.copy(txid="11".repeat(32)),raw,owner,200) }
        assertThrows(IllegalArgumentException::class.java) { PreviousOutputVerifier.verify(claim,raw,owner.copy(script=ByteArray(22)),200) }
        assertThrows(IllegalArgumentException::class.java) { PreviousOutputVerifier.verify(claim,raw+byteArrayOf(0),owner,200) }
    }
    private fun output(value: Long, height: Long = 1, coinbase: Boolean = false, id: Int = 1) =
        VerifiedOutput(OutputClaim(id.toString(16).padStart(64,'0'),0,value,height),coinbase)
    @Test fun feeChangeAndDustAreExact() {
        val plan = SpendPlanner.plan(listOf(output(10_000)),200,5_000,2,22)
        assertEquals(142,plan.estimatedVbytes)
        assertEquals(284,plan.fee)
        assertEquals(4716,plan.change)
        assertEquals(10_000,plan.amount+plan.fee+plan.change)
        val dust = SpendPlanner.plan(listOf(output(5_300)),200,5_000,2,22)
        assertEquals(0,dust.change)
        assertEquals(300,dust.fee)
    }
    @Test fun maturityBoundaryAndPendingAreExcluded() {
        assertThrows(IllegalStateException::class.java) { SpendPlanner.plan(listOf(output(10_000,102,true)),200,5_000,1,22) }
        assertEquals(1,SpendPlanner.plan(listOf(output(10_000,101,true)),200,5_000,1,22).inputs.size)
        assertThrows(IllegalStateException::class.java) { SpendPlanner.plan(listOf(output(10_000,0)),200,5_000,1,22) }
    }
    @Test fun duplicatesAndInvalidClaimsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { SpendPlanner.plan(List(2){output(10_000)},200,5_000,1,22) }
        assertThrows(IllegalArgumentException::class.java) { SpendPlanner.plan(listOf(output(MAX_WISPS+1)),200,5_000,1,22) }
        assertThrows(IllegalArgumentException::class.java) { SpendPlanner.plan(listOf(output(10_000,201)),200,5_000,1,22) }
        assertThrows(IllegalArgumentException::class.java) { SpendPlanner.plan(listOf(output(10_000)),200,5_000,0,22) }
        assertThrows(IllegalArgumentException::class.java) { SpendPlanner.plan(listOf(output(10_000)),200,293,1,22) }
        assertThrows(IllegalArgumentException::class.java) { SpendPlanner.plan(listOf(output(10_000)),200,545,1,25) }
    }
}
