package org.twistcoin.wallet

import org.json.JSONObject
import java.math.BigDecimal

fun exactLong(json: JSONObject, key: String): Long = try {
    BigDecimal(json.get(key).toString()).longValueExact()
} catch (e: Exception) {
    throw IllegalArgumentException("The explorer returned an invalid integer field: $key.",e)
}
