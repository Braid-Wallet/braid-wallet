package org.twistcoin.wallet

import org.junit.Test
import org.junit.Assert.*
import org.bitcoinj.core.Base58
import org.json.JSONObject

class WatchListTest {
    @Test fun savesCanonicalAddressAndRenamesWithoutDuplicates() {
        val saved = WatchList.upsert(emptyList(),TwistAddress.EXAMPLE_ADDRESS.uppercase()," Mining ")
        assertEquals(TwistAddress.EXAMPLE_ADDRESS,saved.single().address)
        assertEquals("Mining",saved.single().name)
        val renamed = WatchList.upsert(saved,TwistAddress.EXAMPLE_ADDRESS,"Rewards")
        assertEquals(1,renamed.size)
        assertEquals("Rewards",renamed.single().name)
        assertEquals(renamed,WatchList.decode(WatchList.encode(renamed)))
    }
    @Test fun rejectsInvalidAddressAndUnusableNames() {
        assertThrows(Exception::class.java) { WatchList.upsert(emptyList(),"invalid","Name") }
        listOf("", " ","x".repeat(41),"line\nbreak").forEach { name ->
            assertThrows(IllegalArgumentException::class.java) { WatchList.upsert(emptyList(),TwistAddress.EXAMPLE_ADDRESS,name) }
        }
    }
    @Test fun enforcesLimitButAllowsRenameAndRemoval() {
        var list = emptyList<WatchedAddress>()
        for (i in 0 until WatchList.LIMIT) list = WatchList.upsert(list,Base58.encodeChecked(65,ByteArray(20) { i.toByte() }),"Address $i")
        assertThrows(IllegalArgumentException::class.java) { WatchList.upsert(list,TwistAddress.EXAMPLE_ADDRESS,"Extra") }
        assertEquals(WatchList.LIMIT,WatchList.upsert(list,list.first().address,"Renamed").size)
        val removed = list.filterNot { it.address == list.first().address }
        assertEquals(WatchList.LIMIT,WatchList.upsert(removed,TwistAddress.EXAMPLE_ADDRESS,"Extra").size)
    }
    @Test fun corruptedFutureAndDuplicateStoredListsAreDiscarded() {
        assertTrue(WatchList.decode("broken").isEmpty())
        val list = WatchList.upsert(emptyList(),TwistAddress.EXAMPLE_ADDRESS,"Mining")
        assertTrue(WatchList.decode(JSONObject(WatchList.encode(list)).put("version",2).toString()).isEmpty())
        assertTrue(WatchList.decode(WatchList.encode(list + list)).isEmpty())
    }
}
