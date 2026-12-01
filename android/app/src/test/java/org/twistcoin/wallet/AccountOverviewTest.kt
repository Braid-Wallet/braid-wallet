package org.twistcoin.wallet
import org.junit.Test
import org.junit.Assert.*
class AccountOverviewTest {
    private fun output(id: Int,value: Long,height: Long,coinbase: Boolean=false)=VerifiedOutput(OutputClaim(id.toString(16).padStart(64,'0'),0,value,height),coinbase)
    @Test fun separatesPendingImmatureReservedAndAvailableWithoutDoubleCounting() {
        val immature=output(1,2000,102,true); val mature=output(2,3000,101,true)
        val reserved=output(3,4000,1); val pending=output(4,5000,0)
        val totals=AccountOverview.summarize(200,listOf(immature,mature,reserved,pending),setOf("${reserved.claim.txid}:0"),emptyList())
        assertEquals(9000,totals.confirmed); assertEquals(2000,totals.immature); assertEquals(5000,totals.pending)
        assertEquals(4000,totals.reserved); assertEquals(3000,totals.available)
    }
    @Test fun refusesDuplicateOutputsAndOverRangeTotals() {
        val output=output(1,1000,1)
        assertThrows(IllegalArgumentException::class.java) { AccountOverview.summarize(200,listOf(output,output),emptySet(),emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { AccountOverview.summarize(200,listOf(output(1,MAX_WISPS,1),output(2,1,1)),emptySet(),emptyList()) }
    }
}
