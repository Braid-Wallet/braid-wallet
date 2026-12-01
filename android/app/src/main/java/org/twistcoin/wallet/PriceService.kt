package org.twistcoin.wallet

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/**
 * Market prices for the portfolio total (display only). Kraken's public ticker first, CoinGecko's keyless API as a fallback.
 * TwistCoin has no trustworthy market, so it is never priced. Only coin names and the currency are sent; no addresses.
 */
internal data class Prices(val currency: String, val perCoin: Map<Chain,Double>, val at: Long)

internal object PriceService {
    private const val PREFS="prices"
    fun cached(context: Context, currency: String): Prices? = runCatching {
        val p=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        if(p.getString("currency",null)!=currency) return null
        Prices(currency,Chain.values().associateWith { java.lang.Double.longBitsToDouble(p.getLong(it.name,0)) }.filterValues { it>0 },p.getLong("at",0))
    }.getOrNull()?.takeIf { it.perCoin.isNotEmpty() }

    fun refresh(context: Context, currency: String): Prices {
        require(currency in FiatPreference.currencies)
        val prices=runCatching { kraken(currency) }.recoverCatching { coingecko(currency) }.getOrThrow()
        require(prices.isNotEmpty() && prices.values.all { it>0 && it<10_000_000 })
        val editor=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString("currency",currency).putLong("at",System.currentTimeMillis())
        prices.forEach { (chain,value) -> editor.putLong(chain.name,java.lang.Double.doubleToRawLongBits(value)) }
        editor.apply()
        return Prices(currency,prices,System.currentTimeMillis())
    }
    private fun get(url: String) = ExplorerRepository.readConnection(URL(url).openConnection() as HttpURLConnection)
    private fun kraken(currency: String): Map<Chain,Double> {
        val json=get("https://api.kraken.com/0/public/Ticker?pair=XBT$currency,BCH$currency")
        require(json.getJSONArray("error").length()==0)
        val result=json.getJSONObject("result")
        val out=HashMap<Chain,Double>()
        result.keys().forEach { key -> val price=result.getJSONObject(key).getJSONArray("c").getString(0).toDouble()
            if(key.endsWith(currency) && (key.startsWith("XXBT") || key.startsWith("XBT"))) out[Chain.BTC]=price
            if(key.endsWith(currency) && key.startsWith("BCH")) out[Chain.BCH]=price }
        require(out.size==2)
        return out
    }
    private fun coingecko(currency: String): Map<Chain,Double> {
        val c=currency.lowercase()
        val json=get("https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,bitcoin-cash&vs_currencies=$c")
        return mapOf(Chain.BTC to json.getJSONObject("bitcoin").getDouble(c),Chain.BCH to json.getJSONObject("bitcoin-cash").getDouble(c))
    }
    /** Value in the user's currency of an amount in satoshis. */
    fun value(prices: Prices?, chain: Chain, sats: Long): Double? = prices?.perCoin?.get(chain)?.let { it*sats/100_000_000.0 }
    fun symbol(currency: String) = when(currency) { "GBP"->"£"; "EUR"->"€"; else->"$" }
    fun format(currency: String, value: Double): String {
        val symbol=symbol(currency)
        return symbol+java.text.DecimalFormat("#,##0.00",java.text.DecimalFormatSymbols(java.util.Locale.UK)).format(value)
    }
}
