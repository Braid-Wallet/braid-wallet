package org.twistcoin.wallet

internal data class KeyLocation(val branch: Int, val index: Int) {
    init { require(branch in 0..1 && index in 0..1_000_000) }
}

/** Derives inputs and change from the stored recovery convention, never accepts an external change key. */
internal object WalletSpendSigner {
    fun sign(words: List<String>, descriptor: RecoveryDescriptor, plan: SpendPlan, recipient: TwistAddress,
             changeIndex: Int, reviewedChange: TwistAddress, locations: Map<Pair<String,Int>,KeyLocation>,
             previous: Map<String,ByteArray>, tip: Long, rate: Long): ByteArray {
        require(plan.inputs.size in 1..SpendPlanner.maxInputs(69L)) { "Too many coins for one payment" }
        KeyLocation(1,changeIndex)
        val change = WalletDerivation.address(words,descriptor.coinType,1,changeIndex)
        require(change.script.contentEquals(reviewedChange.script)) { "Reviewed change is not this wallet's change address" }
        // One key per coin, derived in a loop (no nesting, so hundreds of coins are fine).
        val inputLocations = plan.inputs.map { output -> locations[output.claim.txid to output.claim.index] ?: error("Missing wallet derivation for input") }
        return WalletDerivation.withSigningKeys(words,descriptor.coinType,inputLocations) { keys ->
            LocalTransactionSigner.sign(plan,recipient,change,keys,previous,tip,rate)
        }
    }
}
