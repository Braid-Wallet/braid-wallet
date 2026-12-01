package org.twistcoin.wallet
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.bitcoinj.core.*
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.ScriptBuilder
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],shadows=[AtomicFileRenameShadow::class])
class TransactionBroadcasterTest {
    @Test fun singleAttemptGatePersistsEvenForDifferentInputsAndAfterAcceptance() {
        val first="ab".repeat(32)
        BroadcastJournal(context).begin(first,setOf("${"11".repeat(32)}:0"),requireEmpty=true)
        assertThrows(IllegalArgumentException::class.java) {
            BroadcastJournal(context).begin("cd".repeat(32),setOf("${"22".repeat(32)}:0"),requireEmpty=true)
        }
        BroadcastJournal(context).accepted(first)
        assertThrows(IllegalArgumentException::class.java) {
            BroadcastJournal(context).begin("ef".repeat(32),setOf("${"33".repeat(32)}:0"),requireEmpty=true)
        }
        assertEquals(1,BroadcastJournal(context).read().size)
    }

    @Test fun concurrentDistinctTestTransactionsAllowOnlyOneJournalReservation() {
        val executor=java.util.concurrent.Executors.newFixedThreadPool(2)
        val start=java.util.concurrent.CountDownLatch(1)
        try {
            val results=listOf("ab","cd").map { prefix -> executor.submit<Boolean> {
                start.await()
                runCatching { BroadcastJournal(context).begin(prefix.repeat(32),setOf("${prefix.repeat(32)}:0"),requireEmpty=true) }.isSuccess
            } }
            start.countDown()
            assertEquals(1,results.count { it.get(10,java.util.concurrent.TimeUnit.SECONDS) })
            assertEquals(1,BroadcastJournal(context).read().size)
        } finally { start.countDown(); executor.shutdownNow() }
    }
    private lateinit var context: Context
    @Before fun clean() {
        context=ApplicationProvider.getApplicationContext()
        val segments=File(context.noBackupFilesDir,"broadcast-journal-segments")
        check(segments.canonicalFile.parentFile == context.noBackupFilesDir.canonicalFile)
        segments.deleteRecursively()
        listOf("broadcast-journal.json","broadcast-journal.json.bak","broadcast-journal.json.new").forEach { File(context.noBackupFilesDir,it).delete() }
    }
    private fun fixture(): Pair<ByteArray,String> {
        val key=ECKey.fromPrivate(BigInteger.valueOf(2))
        val owner=TwistAddress("",ScriptBuilder.createP2WPKHOutputScript(key).program,"Native SegWit")
        val hex="0100000001"+"00".repeat(32)+"ffffffff020101ffffffff01"+"102700000000000016"+owner.scriptHex+"00000000"
        val raw=hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val id=Transaction(MainNetParams.get(),raw).txId.toString()
        val output=PreviousOutputVerifier.verify(OutputClaim(id,0,10_000,1),raw,owner,200)
        val plan=SpendPlanner.plan(listOf(output),200,5_000,2,22)
        val signed=LocalTransactionSigner.sign(plan,owner,owner,listOf(key),mapOf(id to raw),200,2)
        return signed to Transaction(MainNetParams.get(),signed).txId.toString()
    }
    private fun features()=JSONObject().put("genesis_hash",ExplorerRepository.GENESIS)
    @Test fun simultaneousJournalInstancesOnlyReserveAnInputOnce() {
        val input="11".repeat(32)+":0"
        val ready=java.util.concurrent.CountDownLatch(2)
        val start=java.util.concurrent.CountDownLatch(1)
        val executor=java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val futures=listOf("22".repeat(32),"33".repeat(32)).map { id -> executor.submit<Boolean> {
                val journal=BroadcastJournal(context)
                ready.countDown(); check(start.await(5,java.util.concurrent.TimeUnit.SECONDS))
                try { journal.begin(id,setOf(input)); true } catch(error: IllegalArgumentException) { false }
            } }
            assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS)); start.countDown()
            assertEquals(1,futures.count { it.get(10,java.util.concurrent.TimeUnit.SECONDS) })
            assertEquals(1,BroadcastJournal(context).read().size)
            assertEquals(setOf(input),BroadcastJournal(context).reservedInputs())
        } finally { start.countDown(); executor.shutdownNow() }
    }
    @Test fun concurrentDistinctInputsDoNotLoseEitherRecord() {
        val ready=java.util.concurrent.CountDownLatch(2)
        val start=java.util.concurrent.CountDownLatch(1)
        val executor=java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val futures=listOf("22".repeat(32),"33".repeat(32)).mapIndexed { index,id -> executor.submit {
                val journal=BroadcastJournal(context)
                ready.countDown(); check(start.await(5,java.util.concurrent.TimeUnit.SECONDS))
                journal.begin(id,setOf("11".repeat(32)+":$index")); journal.accepted(id)
            } }
            assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS)); start.countDown()
            futures.forEach { it.get(10,java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(2,BroadcastJournal(context).read().size)
            assertTrue(BroadcastJournal(context).read().values.all { it==BroadcastStatus.ACCEPTED })
            assertEquals(2,BroadcastJournal(context).reservedInputs().size)
        } finally { start.countDown(); executor.shutdownNow() }
    }
    @Test fun conflictingReservationsInStoredJournalFailClosed() {
        val entries=JSONObject()
        for(id in listOf("22".repeat(32),"33".repeat(32))) entries.put(id,JSONObject()
            .put("status","UNKNOWN").put("inputs",org.json.JSONArray().put("11".repeat(32)+":0")))
        File(context.noBackupFilesDir,"broadcast-journal.json").writeText(JSONObject().put("version",2).put("records",entries).toString())
        assertThrows(IllegalArgumentException::class.java) { BroadcastJournal(context).read() }
        assertThrows(IllegalArgumentException::class.java) { BroadcastJournal(context).reservedInputs() }
    }
    @Test fun reservesInputsAcrossDifferentTransactionIdsAndRestarts() {
        val journal=BroadcastJournal(context)
        val input="11".repeat(32)+":0"
        journal.begin("22".repeat(32),setOf(input))
        assertTrue(input in BroadcastJournal(context).reservedInputs())
        assertThrows(IllegalArgumentException::class.java) { BroadcastJournal(context).begin("33".repeat(32),setOf(input)) }
        journal.accepted("22".repeat(32))
        assertThrows(IllegalArgumentException::class.java) { journal.begin("33".repeat(32),setOf(input)) }
        journal.begin("44".repeat(32),setOf("11".repeat(32)+":1"))
        assertEquals(2,journal.reservedInputs().size)
    }
    @Test fun acceptancePersistsAndDuplicateDoesNotTransmitAgain() {
        val (raw,id)=fixture(); var sends=0
        val broadcaster=TransactionBroadcaster(BroadcastJournal(context)) { method,_ -> if(method=="server.features") features() else { sends++; id } }
        assertEquals(id,broadcaster.submit(raw,id))
        assertEquals(BroadcastStatus.ACCEPTED,BroadcastJournal(context).read()[id])
        assertThrows(IllegalArgumentException::class.java) { broadcaster.submit(raw,id) }
        assertEquals(1,sends)
    }
    @Test fun timeoutRemainsUnknownAfterRestartAndPreventsAutomaticRetry() {
        val (raw,id)=fixture(); var sends=0
        val call: (String,org.json.JSONArray)->Any = { method,_ -> if(method=="server.features") features() else { sends++; throw java.io.IOException("Synthetic timeout") } }
        assertThrows(java.io.IOException::class.java) { TransactionBroadcaster(BroadcastJournal(context),call).submit(raw,id) }
        assertEquals(BroadcastStatus.UNKNOWN,BroadcastJournal(context).read()[id])
        assertThrows(IllegalArgumentException::class.java) { TransactionBroadcaster(BroadcastJournal(context),call).submit(raw,id) }
        assertEquals(1,sends)
    }
    @Test fun mismatchedReviewedIdNeverReachesNetwork() {
        val (raw,_)=fixture(); var calls=0
        val broadcaster=TransactionBroadcaster(BroadcastJournal(context)) { _,_ -> calls++; features() }
        assertThrows(IllegalArgumentException::class.java) { broadcaster.submit(raw,"11".repeat(32)) }
        assertEquals(0,calls)
        assertTrue(BroadcastJournal(context).read().isEmpty())
    }
    @Test fun rolloverPreservesOldReservationsAndUpdatesTheCorrectSegmentAfterRestart() {
        val journal=BroadcastJournal(context)
        val ids=(1..105).map { "%064x".format(it) }
        for((index,id) in ids.withIndex()) journal.begin(id,setOf("11".repeat(32)+":$index"))
        val legacy=File(context.noBackupFilesDir,"broadcast-journal.json").readBytes()
        assertEquals(3,JSONObject(String(legacy,Charsets.UTF_8)).getInt("version"))
        val restarted=BroadcastJournal(context)
        assertEquals(105,restarted.read().size)
        assertEquals(105,restarted.reservedInputs().size)
        restarted.accepted(ids.last())
        assertArrayEquals(legacy,File(context.noBackupFilesDir,"broadcast-journal.json").readBytes())
        assertEquals(BroadcastStatus.ACCEPTED,BroadcastJournal(context).read()[ids.last()])
        assertEquals(BroadcastStatus.UNKNOWN,BroadcastJournal(context).read()[ids.first()])
        assertThrows(IllegalArgumentException::class.java) { restarted.begin("ff".repeat(32),setOf("11".repeat(32)+":0")) }
        assertThrows(IllegalArgumentException::class.java) { restarted.begin(ids.first(),setOf("22".repeat(32)+":0")) }
    }
    @Test fun rolloverBeforeByteLimitSupportsLargeInputReservations() {
        val journal=BroadcastJournal(context)
        for(index in 1..12) journal.begin("%064x".format(index),(0 until 100).map { "%064x:%d".format(index+100,it) }.toSet())
        assertEquals(1200,BroadcastJournal(context).reservedInputs().size)
        assertTrue(File(context.noBackupFilesDir,"broadcast-journal-segments").listFiles()!!.isNotEmpty())
        assertTrue(File(context.noBackupFilesDir,"broadcast-journal.json").length() <= 65_536)
    }
    @Test fun onePaymentOfSixHundredCoinsIsRecorded() {
        val inputs=(0 until 600).map { "%064x:%d".format(7,it) }.toSet()
        BroadcastJournal(context).begin("ab".repeat(32),inputs)
        assertEquals(inputs,BroadcastJournal(context).reservedInputs())
        assertThrows(IllegalArgumentException::class.java) { BroadcastJournal(context).begin("cd".repeat(32),(0 until 601).map { "%064x:%d".format(8,it) }.toSet()) }
    }
    @Test fun corruptOverflowSegmentBlocksNewReservationsWithoutDiscardingHistory() {
        val directory=File(context.noBackupFilesDir,"broadcast-journal-segments")
        assertTrue(directory.mkdirs())
        val damaged=File(directory,"segment-000.json")
        damaged.writeText("broken")
        assertThrows(org.json.JSONException::class.java) { BroadcastJournal(context).begin("22".repeat(32),setOf("11".repeat(32)+":0")) }
        assertEquals("broken",damaged.readText())
    }
    @After fun cleanSegments() {
        val segments=File(context.noBackupFilesDir,"broadcast-journal-segments")
        check(segments.canonicalFile.parentFile == context.noBackupFilesDir.canonicalFile)
        segments.deleteRecursively()
    }
    @Test fun unfinishedOverflowWriteFailsClosedAndIsPreserved() {
        val directory=File(context.noBackupFilesDir,"broadcast-journal-segments")
        assertTrue(directory.mkdirs())
        val incomplete=File(directory,"segment-000.json.new")
        incomplete.writeText("unfinished")
        assertThrows(IllegalArgumentException::class.java) { BroadcastJournal(context).reservedInputs() }
        assertThrows(IllegalArgumentException::class.java) { BroadcastJournal(context).begin("22".repeat(32),setOf("11".repeat(32)+":0")) }
        assertEquals("unfinished",incomplete.readText())
    }
    @Test fun overflowBackupRecoversReservationsAfterInterruptedReplacement() {
        val directory=File(context.noBackupFilesDir,"broadcast-journal-segments")
        assertTrue(directory.mkdirs())
        val id="22".repeat(32); val input="11".repeat(32)+":0"
        val record=JSONObject().put("status","UNKNOWN").put("inputs",org.json.JSONArray().put(input))
        val content=JSONObject().put("version",2).put("records",JSONObject().put(id,record)).toString()
        File(directory,"segment-000.json.bak").writeText(content)
        File(directory,"segment-000.json").writeText("interrupted replacement")
        val journal=BroadcastJournal(context)
        assertEquals(setOf(input),journal.reservedInputs())
        journal.accepted(id)
        assertEquals(BroadcastStatus.ACCEPTED,BroadcastJournal(context).read()[id])
        assertEquals(setOf(input),BroadcastJournal(context).reservedInputs())
    }
    @Test fun duplicateReservationsAcrossSegmentsFailClosed() {
        val id="22".repeat(32); val input="11".repeat(32)+":0"
        BroadcastJournal(context).begin(id,setOf(input))
        val directory=File(context.noBackupFilesDir,"broadcast-journal-segments")
        assertTrue(directory.mkdirs())
        val record=JSONObject().put("status","ACCEPTED").put("inputs",org.json.JSONArray().put(input))
        File(directory,"segment-000.json").writeText(JSONObject().put("version",2).put("records",JSONObject().put("33".repeat(32),record)).toString())
        assertThrows(IllegalArgumentException::class.java) { BroadcastJournal(context).read() }
        assertThrows(IllegalArgumentException::class.java) { BroadcastJournal(context).begin("44".repeat(32),setOf("55".repeat(32)+":0")) }
    }
}



