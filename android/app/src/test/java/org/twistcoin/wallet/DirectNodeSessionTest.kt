package org.twistcoin.wallet

import org.json.JSONArray
import org.junit.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.rules.TemporaryFolder
import java.io.File

class DirectNodeSessionTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun livePublicNodesResumeAndRejectUnscannedAddresses() {
        assumeTrue(System.getenv("TWIST_LIVE_HEADERS") == "1")
        val owner=WalletDerivation.address(WalletEntropy.recoveryWords(ByteArray(32)),8433,0,0)
        val directory=temporary.newFolder()
        var firstHeight=0L
        DirectNodeSession.connect(listOf(owner),directory).use { connection ->
            val snapshot=FulcrumSpendRepository(connection::call).load(owner)
            firstHeight=snapshot.tip
            assertTrue(firstHeight > 144)
            try {
                connection.call("blockchain.scripthash.listunspent",JSONArray().put("ff".repeat(32)))
                fail("Unscanned address accepted")
            } catch (_: UnscannedAddressException) { }
        }
        val started=System.nanoTime()
        DirectNodeSession.connect(listOf(owner),directory).use { connection ->
            val snapshot=FulcrumSpendRepository(connection::call).load(owner)
            assertTrue(snapshot.tip >= firstHeight)
            val output=System.getenv("TWIST_LIVE_HEADERS_RESULT") ?: error("Evidence path required")
            File(output).resolveSibling("direct-session-resume-verified.json").writeText("{\"firstHeight\":$firstHeight,\"resumedHeight\":${snapshot.tip},\"resumeMillis\":${(System.nanoTime()-started)/1_000_000},\"unscannedAddressRejected\":true,\"privateKeys\":0,\"broadcastAttempted\":false}")
        }
    }
}
