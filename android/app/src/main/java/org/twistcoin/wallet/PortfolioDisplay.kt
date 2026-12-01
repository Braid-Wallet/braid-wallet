package org.twistcoin.wallet

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll

/** Explorer-reported display data. Never passed to transaction construction or signing. */
internal data class PortfolioDisplay(val tip: Long, val confirmed: Long, val pending: Long?,
    val history: List<Pair<String,Long>>, val snapshots: List<WalletSnapshot>)

internal fun portfolioDisplay(snapshots: List<WalletSnapshot>): PortfolioDisplay {
    val unique=snapshots.distinctBy { it.address.scriptHex }
    val confirmed=unique.fold(0L) { sum,item -> Math.addExact(sum,item.confirmedWisps) }
    require(confirmed in 0..MAX_WISPS)
    val pending=if(unique.all { it.pendingWisps!=null }) unique.fold(0L) { sum,item -> Math.addExact(sum,item.pendingWisps!!) } else null
    val history=linkedMapOf<String,Long>()
    unique.forEach { snapshot -> snapshot.history.forEach { item -> history[item.txid]=maxOf(history[item.txid] ?: -1,item.height) } }
    return PortfolioDisplay(unique.maxOfOrNull { it.tip } ?: 0,confirmed,pending,history.toList().sortedByDescending { if(it.second<=0) Long.MAX_VALUE else it.second } /* unconfirmed first */,unique)
}

internal suspend fun loadPortfolioDisplay(addresses: List<TwistAddress>, repository: ExplorerRepository = ExplorerRepository()): PortfolioDisplay {
    val owners=addresses.distinctBy { it.scriptHex }
    require(owners.size<=1000)
    // A total is published only after all owned addresses succeed; failure never becomes zero.
    // Network genesis and tip are checked once, then addresses load six at a time (balance only, no per-transaction lookups).
    val tip=repository.checkedTip()
    val slots=kotlinx.coroutines.sync.Semaphore(6)
    return kotlinx.coroutines.coroutineScope {
        portfolioDisplay(owners.map { address -> async { slots.acquire(); try { repository.loadBalance(address,tip) } finally { slots.release() } } }.awaitAll())
    }
}

/** Last confirmed balances, kept on this phone so the Wallet page can show them instantly while it updates. Display only. */
internal object PortfolioCache {
    private const val PREFS="portfolio-cache"
    fun save(context: android.content.Context, display: PortfolioDisplay, at: Long) {
        val json=org.json.JSONObject().put("tip",display.tip).put("at",at)
        val balances=org.json.JSONObject(); display.snapshots.forEach { balances.put(it.address.text,it.confirmedWisps) }
        json.put("balances",balances)
        context.getSharedPreferences(PREFS,android.content.Context.MODE_PRIVATE).edit().putString("latest",json.toString()).apply()
    }
    /** Cached display for exactly these addresses, or null if anything is missing or unreadable. */
    fun read(context: android.content.Context, addresses: List<TwistAddress>): Pair<PortfolioDisplay,Long>? = runCatching {
        val json=org.json.JSONObject(context.getSharedPreferences(PREFS,android.content.Context.MODE_PRIVATE).getString("latest",null) ?: return null)
        val balances=json.getJSONObject("balances"); val tip=json.getLong("tip"); val at=json.getLong("at")
        val owners=addresses.distinctBy { it.scriptHex }
        if(owners.isEmpty() || owners.any { !balances.has(it.text) }) return null
        portfolioDisplay(owners.map { WalletSnapshot(it,balances.getLong(it.text).also { v -> require(v in 0..MAX_WISPS) },null,emptyList(),0,tip,at,0) }) to at
    }.getOrNull()
}
