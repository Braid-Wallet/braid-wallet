package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File

class DirectWalletSyncTest {
    @Test fun livePublicOnlyWalletScan() {
        assumeTrue(System.getenv("TWIST_LIVE_HEADERS") == "1")
        val script="0014c058bf431fc215e1a8110f2dba53834f91cde331".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val snapshot=DirectWalletSync.synchronize(listOf(script))
        assertTrue(snapshot.tip.height > 144)
        assertEquals(0,snapshot.wallet.keyChainGroupSize)
        assertEquals(1,snapshot.wallet.watchedScripts.size)
        val output=System.getenv("TWIST_LIVE_HEADERS_RESULT") ?: error("Evidence path required")
        File(output).resolveSibling("direct-wallet-scan-verified.json").writeText("{\"height\":${snapshot.tip.height},\"hash\":\"${snapshot.tip.hash}\",\"privateKeys\":0,\"watchedScripts\":1,\"transactions\":${snapshot.wallet.getTransactions(true).size},\"broadcastAttempted\":false}")
    }
}
