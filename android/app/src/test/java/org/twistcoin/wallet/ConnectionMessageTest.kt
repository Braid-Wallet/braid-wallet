package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException

class ConnectionMessageTest {
    @Test fun networkFailuresOfferUsefulNextStepsWithoutHostDetails() {
        val message = connectionMessage(UnknownHostException("internal-host.example"))
        assertTrue(message.contains("internet connection"))
        assertFalse(message.contains("internal-host"))
        assertTrue(connectionMessage(SocketTimeoutException()).contains("too long"))
        assertTrue(connectionMessage(SSLHandshakeException("certificate")).contains("secure connection"))
    }
    @Test fun malformedDataAndInterruptedReadsDoNotExposeTechnicalDetails() {
        val malformed = org.json.JSONException("Missing internal field balanceSat")
        val message = connectionMessage(malformed)
        assertTrue(message.contains("unreadable data"))
        assertFalse(message.contains("balanceSat"))
        assertTrue(connectionMessage(java.io.EOFException("stream closed")).contains("interrupted"))
        assertFalse(connectionMessage(java.io.EOFException("stream closed")).contains("stream closed"))
    }
    @Test fun networkValidationFailuresAreNotDisguisedAsOffline() {
        val message = "The server is on a different network."
        assertEquals(message, connectionMessage(IllegalArgumentException(message)))
    }
}

