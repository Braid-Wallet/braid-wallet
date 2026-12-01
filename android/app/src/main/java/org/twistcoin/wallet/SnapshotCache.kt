package org.twistcoin.wallet

import org.json.JSONArray
import org.json.JSONObject

/** Public, server-reported data only. Never use this as proof of spendability. */
object SnapshotCache {
    fun encode(snapshot: WalletSnapshot): String = JSONObject().apply {
        put("version", 1)
        put("genesis", ExplorerRepository.GENESIS)
        put("origin", ExplorerRepository.ORIGIN)
        put("address", snapshot.address.text)
        put("balance", snapshot.confirmedWisps)
        put("pending", snapshot.pendingWisps ?: JSONObject.NULL)
        put("count", snapshot.txCount)
        put("tip", snapshot.tip)
        put("time", snapshot.refreshedAt)
        put("offset", snapshot.offset)
        put("history", JSONArray().apply {
            snapshot.history.forEach { item -> put(JSONObject().apply {
                put("txid", item.txid)
                put("height", item.height)
                put("coinbase", item.coinbase ?: JSONObject.NULL)
                put("net",item.netWisps ?: JSONObject.NULL)
                put("timestamp",item.timestamp ?: JSONObject.NULL)
                put("ext",item.external ?: JSONObject.NULL)
                put("mv",item.moved ?: JSONObject.NULL)
            }) }
        })
    }.toString()

    fun decode(text: String?, expectedAddress: String): WalletSnapshot? = runCatching {
        require(text != null && text.length <= 100_000)
        val json = JSONObject(text)
        require(exactLong(json,"version") == 1L)
        require(json.getString("genesis") == ExplorerRepository.GENESIS)
        require(json.getString("origin") == ExplorerRepository.ORIGIN)
        val address = WatchAddress.parse(json.getString("address"))
        require(address.text == WatchAddress.parse(expectedAddress).text)
        val tip = exactLong(json,"tip")
        val balance = exactLong(json,"balance")
        val count = exactLong(json,"count")
        val time = exactLong(json,"time")
        val offset = Math.toIntExact(exactLong(json,"offset"))
        require(tip >= 0 && balance >= 0 && count >= 0 && time > 0 && offset >= 0)
        val rows = json.getJSONArray("history")
        require(rows.length() <= 10 && rows.length() <= count)
        val history = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            val txid = row.getString("txid")
            require(txid.matches(Regex("[0-9a-f]{64}")))
            val height = exactLong(row,"height")
            require(height <= tip)
            val net=if(row.isNull("net")) null else exactLong(row,"net")
            val timestamp=if(row.isNull("timestamp")) null else exactLong(row,"timestamp")
            require(net==null || net in -MAX_WISPS..MAX_WISPS)
            require(timestamp==null || timestamp in 0..253402300799L)
            HistoryItem(txid, height, if (row.isNull("coinbase")) null else row.getBoolean("coinbase"),
                if (height > 0) tip - height + 1 else 0,net,timestamp,
                external=if(row.isNull("ext")) null else row.optBoolean("ext"),
                moved=if(row.isNull("mv")) null else row.optLong("mv").takeIf { it in 0..MAX_WISPS })
        }
        require(history.distinctBy { it.txid }.size == history.size)
        WalletSnapshot(address, balance, if (json.isNull("pending")) null else exactLong(json,"pending"), history, count, tip, time, offset)
    }.getOrNull()
}


