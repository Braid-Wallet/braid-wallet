package org.twistcoin.wallet

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Addresses the Watch tab can follow: TwistCoin, Bitcoin (bc1…, 1…, 3…) and Bitcoin Cash (CashAddr, bitcoincash:q…).
 * Old-style 1…/3… addresses are treated as Bitcoin; Bitcoin Cash must use CashAddr, as everywhere else in the app.
 */
internal object WatchAddress {
    /** Canonical address for any supported coin; throws IllegalArgumentException otherwise. */
    fun parse(input: String): TwistAddress {
        val text=input.trim()
        runCatching { return TwistAddress.parse(text) }
        val chain=chainFor(text) ?: throw IllegalArgumentException("Not a TwistCoin, Bitcoin or Bitcoin Cash address.")
        return ChainAddress.parse(chain,text)
    }
    /** null means TwistCoin. */
    fun chainOf(address: String): Chain? = if(runCatching { TwistAddress.parse(address) }.isSuccess) null else chainFor(address.trim())
    fun unit(address: String): String = chainOf(address)?.symbol ?: "TWIST"

    private fun chainFor(text: String): Chain? {
        val lower=text.lowercase(Locale.ROOT)
        if(lower.startsWith("bitcoincash:")) return Chain.BCH.takeIf { runCatching { ChainAddress.parse(Chain.BCH,text) }.isSuccess }
        if(runCatching { ChainAddress.parse(Chain.BTC,text) }.isSuccess) return Chain.BTC
        if(runCatching { ChainAddress.parse(Chain.BCH,text) }.isSuccess) return Chain.BCH
        return null
    }
}

/** QR contents for the Watch tab: a TwistCoin address, or a Bitcoin / Bitcoin Cash address or payment link. */
internal fun scannedWatchAddress(contents: String): String? = scannedAddress(contents) ?: parsePaymentLink(contents)?.address
    ?: runCatching { WatchAddress.parse(contents.trim().substringBefore('?')).text }.getOrNull()

/** Watch-list amount: TwistCoin to two decimals as before; Bitcoin / Bitcoin Cash in full, since 0.0002 BTC must not show as 0. */
internal fun formatWatchAmount(address: String, wisps: Long): String =
    if(WatchAddress.chainOf(address)==null) formatTwistRounded(wisps)+" TWIST" else formatTwistShort(wisps)+" "+WatchAddress.unit(address)

/** Public balance and a page of history for one watched Bitcoin / Bitcoin Cash address, in the Watch tab's format. */
internal object ChainWatch {
    const val PAGE=10
    fun load(address: TwistAddress, offset: Int = 0): WalletSnapshot {
        val chain=WatchAddress.chainOf(address.text) ?: error("Not a Bitcoin or Bitcoin Cash address")
        require(offset>=0)
        return ChainNetwork.read(chain) { call -> snapshot(chain,address,offset,call) }
    }
    fun snapshot(chain: Chain, address: TwistAddress, offset: Int, call: (String,JSONArray)->Any): WalletSnapshot {
        val tip=exactLong(call("blockchain.headers.subscribe",JSONArray()) as JSONObject,"height"); require(tip>0)
        val balance=call("blockchain.scripthash.get_balance",JSONArray().put(address.electrumHash)) as JSONObject
        val confirmed=exactLong(balance,"confirmed"); val unconfirmed=exactLong(balance,"unconfirmed")
        require(confirmed in 0..MAX_WISPS && unconfirmed in -MAX_WISPS..MAX_WISPS)
        val raw=call("blockchain.scripthash.get_history",JSONArray().put(address.electrumHash)) as JSONArray
        val heights=LinkedHashMap<String,Long>()
        for(i in 0 until raw.length()) { val entry=raw.getJSONObject(i)
            val txid=entry.getString("tx_hash"); require(txid.matches(Regex("[0-9a-f]{64}")))
            heights[txid]=exactLong(entry,"height") }
        val ordered=heights.entries.sortedByDescending { if(it.value<=0) Long.MAX_VALUE else it.value }.map { it.key to it.value }
        val page=ordered.drop(offset).take(PAGE)
        val history=ChainScanner.describe(chain,mapOf(address.scriptHex to address),page,tip,call,PAGE)
        return WalletSnapshot(address,confirmed,unconfirmed,history,ordered.size.toLong(),tip,System.currentTimeMillis(),offset)
    }
}
