package org.twistcoin.wallet

import org.json.JSONArray
import org.json.JSONObject

data class WatchedAddress(val address: String, val name: String)

object WatchList {
    const val LIMIT = 20
    fun upsert(entries: List<WatchedAddress>, input: String, name: String): List<WatchedAddress> {
        val address = WatchAddress.parse(input).text
        val label = name.trim()
        require(label.length in 1..40 && label.none { it.isISOControl() }) { "Use a name of 1–40 characters without line breaks." }
        val index = entries.indexOfFirst { it.address == address }
        if (index >= 0) return entries.mapIndexed { i, entry -> if (i == index) WatchedAddress(address,label) else entry }
        require(entries.size < LIMIT) { "You can save up to $LIMIT public addresses." }
        return entries + WatchedAddress(address,label)
    }
    fun encode(entries: List<WatchedAddress>): String = JSONObject().put("version",1)
        .put("addresses",JSONArray().apply { entries.forEach { put(JSONObject().put("address",it.address).put("name",it.name)) } }).toString()

    fun decode(text: String?): List<WatchedAddress> = runCatching {
        require(text != null && text.length <= 20_000)
        val json = JSONObject(text)
        require(exactLong(json,"version") == 1L)
        val rows = json.getJSONArray("addresses")
        require(rows.length() <= LIMIT)
        var result = emptyList<WatchedAddress>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val updated = upsert(result,row.getString("address"),row.getString("name"))
            require(updated.size > result.size)
            result = updated
        }
        result
    }.getOrDefault(emptyList())
}

