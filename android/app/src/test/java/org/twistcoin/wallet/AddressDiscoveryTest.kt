package org.twistcoin.wallet
import org.junit.Test
import org.junit.Assert.*

class AddressDiscoveryTest {
    @Test fun scansPastSpentHistoryAndRetainsIssuedIndices() {
        val history = setOf(0,19,23)
        val result = AddressDiscovery.scan(0,{ it in history })
        assertEquals(23,result.lastUsed)
        assertEquals(24,result.nextIndex)
        assertEquals(44,result.scanned)
        val issued = AddressDiscovery.scan(40,{ false })
        assertEquals(40,issued.nextIndex)
        assertTrue(issued.scanned > 40)
    }
    @Test fun limitFailureMustNotPretendRecoveryIsComplete() {
        assertThrows(IllegalStateException::class.java) { AddressDiscovery.scan(0,{ true },limit=20) }
        assertEquals(0,AddressDiscovery.scan(0,{ false }).nextIndex)
    }
    @Test fun issuedRangeExtendsRecoveryAndFindsLateHistory() {
        val result=AddressDiscovery.scan(1200,{ it==1199 })
        assertEquals(1199,result.lastUsed)
        assertEquals(1200,result.nextIndex)
        assertEquals(1220,result.scanned)
        val legacy=AddressDiscovery.scan(0,{ it < 1200 })
        assertEquals(1200,legacy.nextIndex)
        assertEquals(1220,legacy.scanned)
        val maximum=AddressDiscovery.scan(1_000_000,{ false })
        assertEquals(1_000_000,maximum.nextIndex)
        assertEquals(1_000_001,maximum.scanned)
    }
}


