package org.twistcoin.wallet

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONObject

internal enum class BroadcastStatus { UNKNOWN, ACCEPTED }
internal data class BroadcastRecord(val status: BroadcastStatus, val inputs: Set<String>)
internal class BroadcastJournal(context: Context) {
    companion object {
        private val monitor = Any()
        /** One payment may spend as many coins as fit in a standard transaction (about 600). */
        private val MAX_INPUTS = SpendPlanner.maxInputs(69L)
        /** Room for one such payment's coin list (about 45 kB) in a single journal file. */
        private const val SEGMENT_BYTES = 65_536
    }
    private val file = AtomicFile(File(context.noBackupFilesDir,"broadcast-journal.json"))
    private val cursor=AtomicFile(File(context.noBackupFilesDir,"broadcast-lookup-cursor"))
    private val directory=File(context.noBackupFilesDir,"broadcast-journal-segments")
    private data class Segment(val file: AtomicFile, val records: Map<String,BroadcastRecord>)
    fun read(): Map<String,BroadcastStatus> = synchronized(monitor) { records().mapValues { it.value.status } }
    fun reservedInputs(): Set<String> = synchronized(monitor) { records().values.flatMap { it.inputs }.toSet() }
    /** Public scheduling hint only; corruption may repeat a lookup but never releases a reservation. */
    private fun readCursor(): String? = try {
        if(!cursor.baseFile.exists() && !File(cursor.baseFile.path+".bak").exists()) null
        else cursor.openRead().use { stream ->
            val bytes=ByteArray(65); var count=0
            while(count < bytes.size) { val size=stream.read(bytes,count,bytes.size-count); if(size<0) break; count+=size }
            String(bytes,0,count,Charsets.UTF_8).takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        }
    } catch(error: Exception) { null }
    fun pendingForReconciliation(): List<String> = synchronized(monitor) {
        val ids=records().filterValues { it.status==BroadcastStatus.UNKNOWN }.keys.sorted()
        val last=readCursor() ?: return@synchronized ids
        ids.filter { it > last } + ids.filter { it <= last }
    }
    fun reconciliationAttempted(id: String) = synchronized(monitor) {
        require(id.matches(Regex("[0-9a-f]{64}")))
        val stream=cursor.startWrite()
        try { stream.write(id.toByteArray(Charsets.UTF_8)); cursor.finishWrite(stream) }
        catch(error: Exception) { cursor.failWrite(stream); throw error }
        check(readCursor()==id) { "Could not save Send status progress" }
    }
    private fun readSegment(file: AtomicFile): Map<String,BroadcastRecord> {
        if(!file.baseFile.exists() && !File(file.baseFile.path+".bak").exists()) return emptyMap()
        val json = file.openRead().use { stream ->
            val buffer = ByteArray(SEGMENT_BYTES+1); var count=0
            while(count < buffer.size) { val size=stream.read(buffer,count,buffer.size-count); if(size<0) break; count+=size }
            require(count <= SEGMENT_BYTES)
            JSONObject(String(buffer,0,count,Charsets.UTF_8))
        }
        require(exactLong(json,"version") in 2..3) { "Send journal requires reconciliation before spending" }
        val records = json.getJSONObject("records")
        require(records.length() <= 100)
        val parsed = records.keys().asSequence().associateWith { id ->
            require(id.matches(Regex("[0-9a-f]{64}")))
            val record=records.getJSONObject(id)
            val entries=record.getJSONArray("inputs")
            require(entries.length() in 1..MAX_INPUTS)
            val inputs=(0 until entries.length()).map { entries.getString(it).also(::validateInput) }.toSet()
            require(inputs.size == entries.length())
            BroadcastRecord(BroadcastStatus.valueOf(record.getString("status")),inputs)
        }
        val allInputs=parsed.values.flatMap { it.inputs }
        require(allInputs.distinct().size == allInputs.size) { "Journal has conflicting input reservations" }
        return parsed
    }
    /** Legacy segment stays in place; each new segment is independently atomic and bounded. */
    private fun segments(): List<Segment> {
        val result=mutableListOf(Segment(file,readSegment(file)))
        if(directory.exists()) {
            require(directory.isDirectory)
            val files=directory.listFiles() ?: error("Cannot read Send journal")
            require(files.size <= 768) { "Send journal storage limit reached" }
            val names=files.map { entry ->
                require(entry.isFile && entry.name.matches(Regex("segment-[0-9]{3}\\.json(\\.bak|\\.new)?"))) { "Unexpected Send journal file" }
                entry.name.removeSuffix(".bak").removeSuffix(".new")
            }.distinct().sorted()
            require(names.size <= 256) { "Send journal storage limit reached" }
            require(files.sumOf { it.length() } <= 8_388_608L) { "Send journal storage limit reached" }
            for(name in names) {
                val atomic=AtomicFile(File(directory,name))
                // A first-write .new without a committed base/backup is uncertainty, never an empty journal.
                require(atomic.baseFile.exists() || File(atomic.baseFile.path+".bak").exists()) { "Incomplete Send journal update" }
                result+=Segment(atomic,readSegment(atomic))
            }
        }
        return result
    }
    private fun records(): Map<String,BroadcastRecord> {
        val merged=linkedMapOf<String,BroadcastRecord>()
        val inputs=mutableSetOf<String>()
        for(segment in segments()) for((id,record) in segment.records) {
            require(!merged.containsKey(id)) { "Duplicate Send journal transaction" }
            require(record.inputs.all { inputs.add(it) }) { "Journal has conflicting input reservations" }
            merged[id]=record
        }
        return merged
    }
    fun begin(id: String, inputs: Set<String>, requireEmpty: Boolean = false) = synchronized(monitor) {
        require(id.matches(Regex("[0-9a-f]{64}")))
        require(inputs.size in 1..MAX_INPUTS); inputs.forEach(::validateInput)
        val existing=records()
        require(!requireEmpty || existing.isEmpty()) { "The one authorised test Send has already been attempted" }
        require(id !in existing) { "Transaction already submitted or outcome unknown; check its status" }
        require(existing.values.none { record -> record.inputs.any { it in inputs } }) { "An input is already reserved by a submitted transaction" }
        val segments=segments()
        val last=segments.last()
        val updated=last.records + (id to BroadcastRecord(BroadcastStatus.UNKNOWN,inputs.toSet()))
        if(updated.size <= 100 && encode(updated).size <= SEGMENT_BYTES) write(last.file,updated)
        else {
            require(segments.size <= 256) { "Send journal storage limit reached; nothing was transmitted" }
            require(directory.isDirectory || directory.mkdirs()) { "Cannot create Send journal storage" }
            // Mark the legacy file before creating overflow: older builds must fail closed.
            if(segments.size==1) write(file,segments.first().records,3)
            val number=segments.size-1
            val target=AtomicFile(File(directory,"segment-%03d.json".format(java.util.Locale.ROOT,number)))
            require(!target.baseFile.exists() && !File(target.baseFile.path+".bak").exists())
            write(target,mapOf(id to BroadcastRecord(BroadcastStatus.UNKNOWN,inputs.toSet())))
        }
        check(records()[id] == BroadcastRecord(BroadcastStatus.UNKNOWN,inputs)) { "Broadcast journal update did not persist" }
    }
    fun accepted(id: String) = synchronized(monitor) {
        records() // Validate all reservations before changing any segment.
        val segment=segments().singleOrNull { id in it.records } ?: error("Unknown journal transaction")
        write(segment.file,segment.records + (id to segment.records.getValue(id).copy(status=BroadcastStatus.ACCEPTED)))
    }
    private fun validateInput(input: String) {
        require(input.matches(Regex("[0-9a-f]{64}:[0-9]{1,10}")))
        require(input.substringAfter(':').toLong() in 0..Int.MAX_VALUE.toLong())
    }
    private fun encode(records: Map<String,BroadcastRecord>, version: Int = 2): ByteArray {
        val entries = JSONObject(); records.forEach { (id,record) -> entries.put(id,JSONObject().put("status",record.status.name).put("inputs",org.json.JSONArray(record.inputs.sorted()))) }
        val bytes = JSONObject().put("version",version).put("records",entries).toString().toByteArray(Charsets.UTF_8)
        return bytes
    }
    private fun write(file: AtomicFile, records: Map<String,BroadcastRecord>, version: Int = if(file.baseFile == this.file.baseFile && directory.exists()) 3 else 2) {
        val bytes=encode(records,version)
        require(bytes.size <= SEGMENT_BYTES) { "Send journal segment is full" }
        val stream=file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) } catch(error: Exception) { file.failWrite(stream); throw error }
        check(readSegment(file) == records) { "Broadcast journal update did not persist" }
    }
}




