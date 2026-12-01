package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.bitcoinj.core.Base58

class SnapshotCacheTest {
    private val address = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
    private val snapshot = WalletSnapshot(address,342000000000,-1,
        listOf(HistoryItem("a".repeat(64), 90, true, 11), HistoryItem("b".repeat(64), 0, null, 0)),
        171,100,123456789,10)

    @Test fun roundTripPreservesExactPublicDataAndOriginalTime() {
        val restored = SnapshotCache.decode(SnapshotCache.encode(snapshot), address.text)!!
        assertEquals(snapshot.confirmedWisps, restored.confirmedWisps)
        assertEquals(-1L, restored.pendingWisps)
        assertEquals(snapshot.refreshedAt, restored.refreshedAt)
        assertEquals(snapshot.history, restored.history)
        assertEquals(10, restored.offset)
    }

    @Test fun damagedOrWrongNetworkCacheIsDiscarded() {
        assertNull(SnapshotCache.decode(null, address.text))
        assertNull(SnapshotCache.decode("broken", address.text))
        listOf("version" to 2, "genesis" to "wrong", "origin" to "https://other.example",
            "balance" to -1, "tip" to -1, "offset" to -1, "time" to 0).forEach { (key,value) ->
            val changed = JSONObject(SnapshotCache.encode(snapshot)).put(key,value).toString()
            assertNull("Must reject $key", SnapshotCache.decode(changed,address.text))
        }
        assertNull(SnapshotCache.decode(SnapshotCache.encode(snapshot), Base58.encodeChecked(65,ByteArray(20))))
    }

    @Test fun cachedZeroIsValidButFutureHeightAndDuplicateHistoryAreRejected() {
        assertEquals(0L,SnapshotCache.decode(SnapshotCache.encode(snapshot.copy(confirmedWisps = 0)),address.text)!!.confirmedWisps)
        assertNull(SnapshotCache.decode(SnapshotCache.encode(snapshot.copy(history = listOf(snapshot.history.first().copy(height = 101)))),address.text))
        assertNull(SnapshotCache.decode(SnapshotCache.encode(snapshot.copy(history = listOf(snapshot.history.first(),snapshot.history.first()))),address.text))
    }
}
