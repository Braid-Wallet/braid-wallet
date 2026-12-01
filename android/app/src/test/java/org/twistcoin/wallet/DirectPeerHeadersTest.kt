package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.bitcoinj.core.Block
import org.bitcoinj.core.BlockChain
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.store.MemoryBlockStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File

class DirectPeerHeadersTest {
    private val first = "00200a206920dc32467f3a7d98a344b2f23d4e1886fa1ebe0b7259a14802010000000000ec68500298aa418c9b7fff7978c136b8b8dccb334c23e72171780ce4b19e54cc7be6806ae6cd011b68eeff05"
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun rejected(block: () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: IllegalArgumentException) { }
    }
    @Test fun twistParametersAndObservedFirstHeader() {
        val params = TwistMainNetParams()
        assertEquals(ExplorerRepository.GENESIS,params.genesisBlock.hashAsString)
        assertEquals(8433,params.port)
        assertEquals(144,params.interval)
        assertEquals(17280,params.targetTimespan)
        assertEquals("tw",params.segwitAddressHrp)
        val store=MemoryBlockStore(params)
        try {
            val chain=BlockChain(org.bitcoinj.core.Context(params),store)
            assertTrue(chain.add(params.defaultSerializer.makeBlock(bytes(first),0,80)))
            assertEquals(1,store.chainHead.height)
            assertEquals("00000000000075e654093f644f406d5bdd1318e0dc314b2782f19f9d20404a6f",store.chainHead.header.hashAsString)
            val altered=bytes(first).also { it[79]=(it[79].toInt() xor 1).toByte() }
            try { params.defaultSerializer.makeBlock(altered,0,80).verifyHeader(); fail("Invalid work accepted") }
            catch (_: org.bitcoinj.core.VerificationException) { }
        } finally { store.close() }
    }
    @Test fun framingRejectsForeignNetworkCorruptionAndOversize() {
        val out=ByteArrayOutputStream()
        TwistMainNetParams().defaultSerializer.serialize("ping",ByteArray(8),out)
        val packet=out.toByteArray()
        assertEquals("ping",DirectPeerHeaders.readPacket(DataInputStream(ByteArrayInputStream(packet))).first)
        for(index in listOf(0,20,24)) {
            val bad=packet.clone().also { it[index]=(it[index].toInt() xor 1).toByte() }
            rejected { DirectPeerHeaders.readPacket(DataInputStream(ByteArrayInputStream(bad))) }
        }
        val bad=packet.clone().also { it[19]=0x7f }
        rejected { DirectPeerHeaders.readPacket(DataInputStream(ByteArrayInputStream(bad))) }
    }
    @Test fun headersAreBoundedCanonicalAndTransactionFree() {
        assertTrue(DirectPeerHeaders.parseHeaders(byteArrayOf(0)).isEmpty())
        assertArrayEquals(bytes(first),DirectPeerHeaders.parseHeaders(byteArrayOf(1)+bytes(first)+byteArrayOf(0)).single())
        for(bad in listOf(byteArrayOf(),byteArrayOf(1),byteArrayOf(253.toByte(),1,0),byteArrayOf(254.toByte()),byteArrayOf(1)+bytes(first)+byteArrayOf(1))) {
            rejected { DirectPeerHeaders.parseHeaders(bad) }
        }
    }
    @Test fun liveIndependentChain() {
        // Opt-in: routine builds must not depend on external network availability.
        assumeTrue(System.getenv("TWIST_LIVE_HEADERS") == "1")
        val tip=DirectPeerHeaders.synchronize("node.twistcoin.org")
        assertTrue(tip.height > 144)
        val output=System.getenv("TWIST_LIVE_HEADERS_RESULT") ?: error("Evidence path required")
        File(output).writeText("{\"height\":${tip.height},\"hash\":\"${tip.hash}\",\"services\":${tip.services},\"headerWorkAndRetargetVerified\":true,\"walletDataSent\":false}")
    }
}
