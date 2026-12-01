package org.twistcoin.wallet

import org.json.JSONObject

/** Bounded public snapshots, isolated by canonical address. */
object SnapshotStore {
    const val LIMIT = 20
    fun record(entries: Map<String,WalletSnapshot>, snapshot: WalletSnapshot): Map<String,WalletSnapshot> {
        // Browsing older pages must not replace the saved latest page.
        if (snapshot.offset != 0) return entries
        return (entries + (snapshot.address.text to snapshot)).entries
            .sortedBy { it.value.refreshedAt }.takeLast(LIMIT).associate { it.key to it.value }
    }
    fun encode(entries: Map<String,WalletSnapshot>): String = JSONObject().put("version",1)
        .put("snapshots",JSONObject().apply { entries.forEach { (address,snapshot) ->
            put(address,JSONObject(SnapshotCache.encode(snapshot)))
        } }).toString()

    fun decode(text: String?): Map<String,WalletSnapshot> = runCatching {
        require(text != null && text.length <= 2_000_000)
        val json = JSONObject(text)
        require(exactLong(json,"version") == 1L)
        val rows = json.getJSONObject("snapshots")
        require(rows.length() <= LIMIT)
        val result = linkedMapOf<String,WalletSnapshot>()
        rows.keys().forEach { address ->
            // One damaged entry must not hide other valid addresses.
            SnapshotCache.decode(rows.optJSONObject(address)?.toString(),address)?.let { snapshot ->
                result[snapshot.address.text] = snapshot
            }
        }
        result
    }.getOrDefault(emptyMap())

    fun restore(text: String?, legacy: String?, address: String): Map<String,WalletSnapshot> {
        val restored = decode(text)
        if (restored.containsKey(address)) return restored
        val old = SnapshotCache.decode(legacy,address) ?: return restored
        // Preserve a pre-upgrade snapshot, including its original timestamp/page.
        return (restored + (old.address.text to old)).entries.sortedBy { it.value.refreshedAt }
            .takeLast(LIMIT).associate { it.key to it.value }
    }
}

