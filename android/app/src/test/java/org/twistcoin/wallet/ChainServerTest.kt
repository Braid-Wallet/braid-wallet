package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test

class ChainServerTest {
    private fun closedPort(): Int = java.net.ServerSocket(0).use { it.localPort }

    @Test fun ownServerDownWithoutBackupNeverFallsBackToPublicServers() {
        var publicTried=false
        val own=ChainServer(FulcrumEndpoint("127.0.0.1",closedPort()),ServerSecurity.PLAIN)
        val error=assertThrows(IllegalStateException::class.java) {
            ChainNetwork.withServer(Chain.BTC,connect={ publicTried=true; error("public") },own=own) { "never" }
        }
        assertTrue(error.message!!.startsWith("Your Bitcoin server could not be reached"))
        assertFalse(publicTried)
    }
    @Test fun ownServerDownWithBackupTriesPublicServers() {
        var publicTried=false
        val own=ChainServer(FulcrumEndpoint("127.0.0.1",closedPort()),ServerSecurity.PLAIN,fallback=true)
        assertThrows(IllegalStateException::class.java) {
            ChainNetwork.withServer(Chain.BCH,connect={ publicTried=true; throw java.io.IOException("offline") },own=own) { "never" }
        }
        assertTrue(publicTried)
    }
    @Test fun selfMadeCertificateNeedsAnApprovedFingerprint() {
        assertThrows(IllegalArgumentException::class.java) { ChainServer(FulcrumEndpoint("umbrel.local",50002),ServerSecurity.PINNED) }
        assertEquals("ABCD 0123",ChainServers.readable("abcd0123"))
    }
    @Test fun breakdownAddsUpToTheShownBalance() {
        val sending=ChainSnapshot(Chain.BTC,100_000,-30_000,emptyList(),emptyList(),0,0,1,1)
        ChainBreakdown.of(sending,5_000).let { assertEquals(70_000,it.spendable); assertEquals(30_000,it.sending); assertEquals(0,it.arriving); assertEquals(75_000,it.total) }
        val arriving=ChainSnapshot(Chain.BTC,100_000,20_000,emptyList(),emptyList(),0,0,1,1)
        ChainBreakdown.of(arriving,0).let { assertEquals(100_000,it.spendable); assertEquals(20_000,it.arriving); assertEquals(100_000,it.total) }
    }
}
