package org.twistcoin.wallet

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONObject

internal data class AddressIndices(val receive: Int = 0, val change: Int = 0, val discoveryRequired: Boolean = false) {
    init { require(receive in 0..1_000_000 && change in 0..1_000_000) }
}

/** Public-only monotonic counters, tied to the wallet's first receiving script. */
internal class AddressIndexStore(context: Context, private val walletId: String) {
    init { require(walletId.matches(Regex("[0-9a-f]{64}"))) }
    private val file = AtomicFile(File(context.noBackupFilesDir,"indices-$walletId.json"))
    fun exists(): Boolean = file.baseFile.exists() || File(file.baseFile.path+".bak").exists()
    @Synchronized fun read(): AddressIndices {
        if (!file.baseFile.exists() && !File(file.baseFile.path+".bak").exists()) return AddressIndices()
        val bytes = file.openRead().use { stream ->
            val buffer = ByteArray(4097)
            var count = 0
            while (count < buffer.size) {
                val read = stream.read(buffer,count,buffer.size-count)
                if (read < 0) break
                count += read
            }
            buffer.copyOf(count)
        }
        require(bytes.size <= 4096) { "Address index file is too large" }
        val json = JSONObject(String(bytes,Charsets.UTF_8))
        require(exactLong(json,"version") in 1..2 && json.getString("wallet") == walletId)
        return AddressIndices(Math.toIntExact(exactLong(json,"receive")),Math.toIntExact(exactLong(json,"change")),if(exactLong(json,"version") == 2L) json.getBoolean("discoveryRequired") else true)
    }
    @Synchronized fun save(indices: AddressIndices) {
        val current = read()
        require(indices.receive >= current.receive && indices.change >= current.change) { "Address counters cannot move backwards" }
        val bytes = JSONObject().put("version",2).put("wallet",walletId).put("receive",indices.receive).put("change",indices.change).put("discoveryRequired",indices.discoveryRequired).toString().toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) } catch(error: Exception) { file.failWrite(stream); throw error }
        check(read() == indices) { "Address counters were not persisted" }
    }
}
