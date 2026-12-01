package org.twistcoin.wallet

import java.net.HttpURLConnection
import java.net.URL
import java.net.SocketTimeoutException
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Test
import org.junit.Assert.*

class ExplorerTransportTest {
    private class Connection(val status: Int = 200, val body: ByteArray = "{\"height\":1}".toByteArray(), val timeout: Boolean = false) : HttpURLConnection(URL(ExplorerRepository.ORIGIN)) {
        var disconnected = false
        var opened = false
        var closed = false
        override fun connect() {}
        override fun usingProxy() = false
        override fun disconnect() { disconnected = true }
        override fun getResponseCode() = status
        override fun getInputStream(): InputStream {
            opened = true
            if (timeout) throw SocketTimeoutException()
            return object : ByteArrayInputStream(body) { override fun close() { closed = true; super.close() } }
        }
    }
    @Test fun successfulReadUsesBoundedTimeoutsAndClosesResources() {
        val c = Connection()
        assertEquals(1, ExplorerRepository.readConnection(c).getInt("height"))
        assertEquals(15000, c.connectTimeout)
        assertEquals(15000, c.readTimeout)
        assertFalse(c.instanceFollowRedirects)
        assertTrue(c.closed && c.disconnected)
    }
    @Test fun redirectsAndServerFailuresDoNotReadResponseBodies() {
        listOf(302,429,500).forEach { status ->
            val c = Connection(status)
            assertThrows(IllegalArgumentException::class.java) { ExplorerRepository.readConnection(c) }
            assertFalse(c.opened)
            assertTrue(c.disconnected)
        }
    }
    @Test fun oversizedAndMalformedBodiesAreRejectedAndClosed() {
        val huge = Connection(body = ByteArray(2_000_001))
        assertThrows(IllegalArgumentException::class.java) { ExplorerRepository.readConnection(huge) }
        assertTrue(huge.closed && huge.disconnected)
        val malformed = Connection(body = "not json".toByteArray())
        assertThrows(org.json.JSONException::class.java) { ExplorerRepository.readConnection(malformed) }
        assertTrue(malformed.closed && malformed.disconnected)
    }
    @Test fun timeoutStillDisconnects() {
        val c = Connection(timeout = true)
        assertThrows(SocketTimeoutException::class.java) { ExplorerRepository.readConnection(c) }
        assertTrue(c.disconnected)
    }
}
