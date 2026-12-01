package org.twistcoin.wallet
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],shadows=[AtomicFileRenameShadow::class])
class BroadcastReconciliationTest {
    private lateinit var journal: BroadcastJournal
    private val raw="0100000001"+"00".repeat(32)+"ffffffff020101ffffffff01"+"102700000000000016"+TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS).scriptHex+"00000000"
    private val id=Transaction(MainNetParams.get(),raw.chunked(2).map { it.toInt(16).toByte() }.toByteArray()).txId.toString()
    @Before fun reset() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        listOf("broadcast-journal.json","broadcast-journal.json.bak","broadcast-journal.json.new","broadcast-lookup-cursor","broadcast-lookup-cursor.bak","broadcast-lookup-cursor.new").forEach { File(context.noBackupFilesDir,it).delete() }
        val segments=File(context.noBackupFilesDir,"broadcast-journal-segments")
        check(segments.canonicalFile.parentFile==context.noBackupFilesDir.canonicalFile)
        segments.deleteRecursively()
        journal=BroadcastJournal(context); journal.begin(id,setOf("11".repeat(32)+":0"))
    }
    @Test fun knownRawTransactionUpdatesStatusWithoutReleasingInputs() {
        val client=BroadcastReconciliation(journal) { method,_ -> if(method=="server.features") JSONObject().put("genesis_hash",ExplorerRepository.GENESIS) else raw }
        assertEquals(BroadcastStatus.ACCEPTED,client.check()[id])
        assertEquals(1,journal.reservedInputs().size)
    }
    @Test fun missingLookupRetainsUnknownOutcomeAndReservation() {
        val client=BroadcastReconciliation(journal) { method,_ -> if(method=="server.features") JSONObject().put("genesis_hash",ExplorerRepository.GENESIS) else throw java.io.IOException("Synthetic absence") }
        assertEquals(BroadcastStatus.UNKNOWN,client.check()[id])
        assertEquals(1,journal.reservedInputs().size)
    }
    @Test fun largePendingJournalAdvancesAfterTimeoutAndRestartWithoutRetransmitting() {
        for(index in 1..105) journal.begin("%064x".format(index),setOf("22".repeat(32)+":$index"))
        var elapsed=0L
        val first=mutableListOf<String>()
        val network: (String,org.json.JSONArray)->Any = { method,params ->
            if(method=="server.features") JSONObject().put("genesis_hash",ExplorerRepository.GENESIS)
            else {
                assertEquals("blockchain.transaction.get",method)
                first+=params.getString(0); elapsed+=20_000_000_000L
                throw java.io.IOException("Synthetic unavailable transaction")
            }
        }
        val result=BroadcastReconciliation(journal,network,{ elapsed }).check()
        assertEquals(106,result.size)
        assertTrue(result.values.all { it==BroadcastStatus.UNKNOWN })
        assertEquals(106,journal.reservedInputs().size)
        assertTrue(first.size in 3..4)
        val context=ApplicationProvider.getApplicationContext<Context>()
        val restarted=BroadcastJournal(context)
        assertEquals("%064x".format(first.last().toInt(16)+1),restarted.pendingForReconciliation().first())
        restarted.reconciliationAttempted(restarted.pendingForReconciliation().maxOrNull()!!)
        assertEquals("%064x".format(1),restarted.pendingForReconciliation().first())
        assertEquals(106,restarted.reservedInputs().size)
    }
    @After fun cleanupOverflow() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val segments=File(context.noBackupFilesDir,"broadcast-journal-segments")
        check(segments.canonicalFile.parentFile==context.noBackupFilesDir.canonicalFile)
        segments.deleteRecursively()
    }
}


