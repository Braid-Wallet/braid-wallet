package org.twistcoin.wallet
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class AddressIndexStoreTest {
    @Test fun preservesWalletCountersAndRejectsRollbackOrCorruption() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val id = "12".repeat(32)
        val base = File(context.noBackupFilesDir,"indices-$id.json")
        listOf(base,File(base.path+".bak"),File(base.path+".new")).forEach { it.delete() }
        val store = AddressIndexStore(context,id)
        assertEquals(AddressIndices(),store.read())
        store.save(AddressIndices(3,2))
        assertEquals(AddressIndices(3,2),AddressIndexStore(context,id).read())
        assertThrows(IllegalArgumentException::class.java) { store.save(AddressIndices(2,2)) }
        assertEquals(AddressIndices(3,2),store.read())
        base.writeText("broken")
        assertThrows(Exception::class.java) { store.read() }
        assertEquals("broken",base.readText())
        assertEquals(AddressIndices(),AddressIndexStore(context,"34".repeat(32)).read())
    }
}
