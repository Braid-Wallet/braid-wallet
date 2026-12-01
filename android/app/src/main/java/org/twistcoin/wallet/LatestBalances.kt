package org.twistcoin.wallet

/** Display-only memory of the last complete balance check. Never used to build or sign a Send. */
internal object LatestBalances {
    @Volatile private var latest: Pair<PortfolioDisplay,Set<String>>?=null
    fun record(display: PortfolioDisplay, importedAddresses: List<String>) { latest=display to importedAddresses.toSet() }
    fun recoveryWallet(): Long? = latest?.let { (display,imported) -> recoveryWalletWisps(display,imported.toList()) }
    fun imported(address: String): Long? = latest?.first?.snapshots?.firstOrNull { it.address.text==address }?.confirmedWisps
}

/** Sum of every owned address that is not an imported key, i.e. the recovery-word wallet. */
internal fun recoveryWalletWisps(display: PortfolioDisplay, importedAddresses: List<String>): Long? {
    val imported=importedAddresses.toSet()
    val hd=display.snapshots.filter { it.address.text !in imported }
    if(hd.isEmpty()) return null
    return hd.fold(0L) { sum,item -> Math.addExact(sum,item.confirmedWisps) }
}

/** Short display form matching the total, e.g. "20" instead of "20.00000000". */
internal fun formatTwistShort(wisps: Long): String = twistFormat(8,java.math.RoundingMode.UNNECESSARY).format(java.math.BigDecimal.valueOf(wisps,8))

/** Headline form: two decimals, rounded down so a balance is never overstated, e.g. "3,558.99". */
internal fun formatTwistRounded(wisps: Long): String = twistFormat(2,java.math.RoundingMode.DOWN).format(java.math.BigDecimal.valueOf(wisps,8))

private fun twistFormat(maxDecimals: Int,rounding: java.math.RoundingMode): java.text.DecimalFormat =
    java.text.DecimalFormat("#,##0.########",java.text.DecimalFormatSymbols(java.util.Locale.UK)).apply {
        maximumFractionDigits=maxDecimals; minimumFractionDigits=0; roundingMode=rounding; isParseBigDecimal=true
    }

/** One-line address for lists: start and end kept, the middle shortened. */
internal fun shortAddress(text: String): String = if(text.length<=22) text else text.take(10)+"…"+text.takeLast(8)

/** Optional names for this wallet's own addresses, kept on the phone (shared with imported-wallet labels). */
internal object OwnedLabels {
    fun read(context: android.content.Context, address: String): String? =
        context.getSharedPreferences("owned-wallet-labels",android.content.Context.MODE_PRIVATE).getString(address,null)?.takeIf { it.isNotBlank() }
    fun write(context: android.content.Context, address: String, name: String) {
        val clean=name.trim().take(32)
        context.getSharedPreferences("owned-wallet-labels",android.content.Context.MODE_PRIVATE).edit().apply { if(clean.isEmpty()) remove(address) else putString(address,clean) }.apply()
    }
}
