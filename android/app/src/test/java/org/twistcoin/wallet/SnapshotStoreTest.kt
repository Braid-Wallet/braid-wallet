package org.twistcoin.wallet

import org.junit.Test
import org.junit.Assert.*
import org.bitcoinj.core.Base58
import org.json.JSONObject

class SnapshotStoreTest {
    private fun snapshot(index: Int, time: Long = index + 1L) = WalletSnapshot(
        TwistAddress.parse(Base58.encodeChecked(65,ByteArray(20) { index.toByte() })),
        index * 100000000L,0,emptyList(),0,100,time,0)

    @Test fun eachAddressKeepsItsOwnAmountAndTimestamp() {
        val one = snapshot(1)
        val two = snapshot(2)
        val restored = SnapshotStore.decode(SnapshotStore.encode(SnapshotStore.record(SnapshotStore.record(emptyMap(),one),two)))
        assertEquals(100000000L,restored[one.address.text]!!.confirmedWisps)
        assertEquals(200000000L,restored[two.address.text]!!.confirmedWisps)
        assertEquals(one.refreshedAt,restored[one.address.text]!!.refreshedAt)
        assertNull(restored[snapshot(3).address.text])
    }
    @Test fun browsingOlderPagesDoesNotReplaceNewestSavedResult() {
        val newest = snapshot(1)
        val store = SnapshotStore.record(emptyMap(),newest)
        assertEquals(store,SnapshotStore.record(store,newest.copy(offset = 10,refreshedAt = 999)))
        val updated = newest.copy(confirmedWisps = 300000000L,refreshedAt = 1000)
        assertEquals(updated,SnapshotStore.record(store,updated)[newest.address.text])
    }
    @Test fun oldestEntryIsEvictedAtCapacityAndCorruptionIsIsolated() {
        var store = emptyMap<String,WalletSnapshot>()
        for (i in 0..SnapshotStore.LIMIT) store = SnapshotStore.record(store,snapshot(i))
        assertEquals(SnapshotStore.LIMIT,store.size)
        assertNull(store[snapshot(0).address.text])
        val broken = JSONObject(SnapshotStore.encode(store))
        broken.getJSONObject("snapshots").getJSONObject(snapshot(1).address.text).put("genesis","wrong")
        val restored = SnapshotStore.decode(broken.toString())
        assertEquals(SnapshotStore.LIMIT - 1,restored.size)
        assertNotNull(restored[snapshot(2).address.text])
        assertTrue(SnapshotStore.decode("broken").isEmpty())
    }
    @Test fun upgradeRetainsOldSnapshotWithoutOverwritingNewerFormat() {
        val old = snapshot(1)
        val migrated = SnapshotStore.restore(null,SnapshotCache.encode(old),old.address.text)
        assertEquals(old.confirmedWisps,migrated[old.address.text]!!.confirmedWisps)
        val newer = old.copy(confirmedWisps = 900000000L,refreshedAt = 100)
        val restored = SnapshotStore.restore(SnapshotStore.encode(mapOf(old.address.text to newer)),SnapshotCache.encode(old),old.address.text)
        assertEquals(newer.confirmedWisps,restored[old.address.text]!!.confirmedWisps)
    }
}
