package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test

class CoinSelectionTest {
    private fun coin(n: Int, value: Long, coinbase: Boolean=true) = VerifiedOutput(OutputClaim("%064x".format(n),0,value,30_000L+n),coinbase)
    private val tip=40_000L
    @Test fun smallCoinsFirstWhenFewAreNeeded() {
        val outputs=(1..150).map { coin(it,2_000_000_000L) }+coin(999,300_000_000_000L,false)
        val plan=SpendPlanner.plan(outputs,tip,100_000_000L,1,22)
        assertEquals(1,plan.inputs.size)
        assertEquals(2_000_000_000L,plan.inputs.single().claim.value)
    }
    @Test fun switchesToLargeCoinInsteadOfHundredsOfRewards() {
        val big=coin(999,300_000_000_000L,false)
        val outputs=(1..150).map { coin(it,2_000_000_000L) }+big
        val plan=SpendPlanner.plan(outputs,tip,250_000_000_000L,1,22) // 2,500 TWIST
        assertEquals(listOf(big),plan.inputs)
        assertTrue(plan.change > 0)
        // The signer re-plans from the chosen inputs only and must reach the identical plan.
        assertEquals(plan,SpendPlanner.plan(plan.inputs,tip,plan.amount,1,22))
    }
    @Test fun manySmallCoinsOnlyStillReportsTooManyBeyondOnePayment() {
        // 750 rewards of 20 TWIST would be needed: more than fit in one payment (about 600).
        val outputs=(1..1000).map { coin(it,2_000_000_000L) }
        try { SpendPlanner.plan(outputs,tip,1_500_000_000_000L,1,22); fail() }
        catch(e: IllegalArgumentException) { assertEquals(SpendPlanner.TOO_MANY_INPUTS,e.message) }
    }
    @Test fun sixHundredRewardsFitInOnePayment() {
        val outputs=(1..700).map { coin(it,2_000_000_000L) }
        val plan=SpendPlanner.plan(outputs,tip,1_000_000_000_000L,1,22) // 10,000 TWIST from 20 TWIST rewards
        assertEquals(501,plan.inputs.size)
        assertEquals(plan,SpendPlanner.plan(plan.inputs,tip,plan.amount,1,22))
    }
    @Test fun handlesThousandsOfCoins() {
        val outputs=(1..4000).map { coin(it,2_000_000_000L) }
        val plan=SpendPlanner.plan(outputs,tip,1_000_000_000L,1,22)
        assertEquals(1,plan.inputs.size)
    }
}
