package org.twistcoin.wallet

internal data class BranchDiscovery(val lastUsed: Int, val nextIndex: Int, val scanned: Int)

/** History, not current balance, determines use: spent addresses must not terminate recovery. */
internal object AddressDiscovery {
    fun scan(nextIssued: Int, hasHistory: (Int) -> Boolean, gap: Int = 20, limit: Int = 1_001_000): BranchDiscovery {
        require(nextIssued in 0..1_000_000 && gap in 1..100 && limit in gap..1_001_000)
        var unused = 0
        var lastUsed = -1
        for (index in 0 until limit) {
            if (hasHistory(index)) { lastUsed=index; unused=0 } else { unused++ }
            if (unused >= gap && index >= nextIssued) {
                return BranchDiscovery(lastUsed,maxOf(nextIssued,lastUsed+1),index+1)
            }
        }
        error("Recovery scan limit reached; increase the scan range before using this wallet")
    }
}


