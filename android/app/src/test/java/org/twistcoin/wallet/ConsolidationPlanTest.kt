package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test

class ConsolidationPlanTest {
    private fun reward(n: Int, height: Long) = VerifiedOutput(OutputClaim("%064x".format(n),0,2_000_000_000L,height),true)
    @Test fun mergesAllMatureRewardsWithNoChange() {
        val tip=35_100L
        val outputs=(1..170).map { reward(it,30_000L+it) } + (171..180).map { reward(it,tip-5) } // last ten immature
        val (eligible,amount)=consolidationPlan(outputs,tip,1,emptySet(),22)
        assertEquals(170,eligible.size) // every mature reward; the ten immature ones wait
        assertTrue(eligible.all { tip-it.claim.height+1 >= 100 })
        val plan=SpendPlanner.plan(outputs,tip,amount,1,22)
        assertEquals(eligible.toSet(),plan.inputs.toSet())
        assertEquals(0L,plan.change)
        assertEquals(170L*2_000_000_000L,plan.amount+plan.fee)
        // The signer re-plans from the reviewed inputs only; it must reach the identical plan.
        assertEquals(plan,SpendPlanner.plan(plan.inputs,tip,plan.amount,1,22))
    }
    @Test fun leavesLargePotAlone() {
        val tip=35_100L
        val pot=VerifiedOutput(OutputClaim("%064x".format(999),0,297_899_989_424L,30_000L),false)
        val outputs=listOf(pot)+(1..3).map { reward(it,30_000L+it) }
        val (eligible,amount)=consolidationPlan(outputs,tip,1,emptySet(),22)
        assertEquals(3,eligible.size)
        assertFalse(pot in eligible)
        val plan=SpendPlanner.plan(outputs,tip,amount,1,22)
        assertEquals(eligible.toSet(),plan.inputs.toSet())
        assertEquals(0L,plan.change)
    }
    @Test fun skipsReservedAndRefusesWhenNothingToMerge() {
        val tip=35_100L
        val outputs=listOf(reward(1,30_000L),reward(2,30_001L))
        val reserved=setOf("${"%064x".format(1)}:0")
        try { consolidationPlan(outputs,tip,1,reserved,22); fail() } catch(e: IllegalArgumentException) { assertEquals("Nothing to consolidate",e.message) }
    }
    @Test fun mergingMoreThanAHundredRewardsLeavesLargeCoinsAlone() {
        val tip=35_100L
        val pot=VerifiedOutput(OutputClaim("f".repeat(64),0,500_000_000_000L,30_000L),false) // 5,000 TWIST
        val outputs=(1..250).map { reward(it,30_000L+it) } + pot
        val (eligible,amount)=consolidationPlan(outputs,tip,1,emptySet(),22)
        assertEquals(250,eligible.size)
        val plan=SpendPlanner.plan(eligible,tip,amount,1,22)
        assertEquals(eligible.toSet(),plan.inputs.toSet())
        assertEquals(0L,plan.change)
        assertEquals(plan,SpendPlanner.plan(plan.inputs,tip,plan.amount,1,22))
    }
}
