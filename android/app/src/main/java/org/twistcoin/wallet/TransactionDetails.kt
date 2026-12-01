package org.twistcoin.wallet

import org.json.JSONObject
import java.math.BigDecimal

data class TransactionDetails(
    val txid: String, val coinbase: Boolean, val receivedWisps: Long,
    val matchingOutputs: Int, val totalOutputs: Int, val virtualBytes: Long
)

fun parseTransactionDetails(response: JSONObject, expectedId: String, address: TwistAddress): TransactionDetails {
    require(expectedId.matches(Regex("[0-9a-f]{64}")))
    require(response.getString("txid") == expectedId) { "The explorer returned a different transaction." }
    val inputs = response.getJSONArray("vin")
    require(inputs.length() > 0) { "The transaction has no inputs." }
    val coinbase = inputs.length() == 1 && inputs.getJSONObject(0).has("coinbase")
    val outputs = response.getJSONArray("vout")
    require(outputs.length() in 1..10_000) { "The explorer returned invalid transaction outputs." }
    var received = 0L
    var matches = 0
    for (index in 0 until outputs.length()) {
        val output = outputs.getJSONObject(index)
        // Parse the JSON decimal text exactly; never multiply a Double.
        val amount = BigDecimal(output.get("value").toString()).movePointRight(8).longValueExact()
        require(amount >= 0) { "The explorer returned a negative transaction output." }
        val script = output.getJSONObject("scriptPubKey").getString("hex")
        require(script.length % 2 == 0 && script.matches(Regex("[0-9a-fA-F]*"))) { "The explorer returned an invalid output script." }
        if (script.equals(address.scriptHex, ignoreCase = true)) {
            received = Math.addExact(received, amount)
            matches++
        }
    }
    val vsize = exactLong(response,"vsize")
    require(vsize > 0) { "The explorer returned an invalid transaction size." }
    return TransactionDetails(expectedId,coinbase,received,matches,outputs.length(),vsize)
}


