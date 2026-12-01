package org.twistcoin.wallet

import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams

internal const val MAX_WISPS = 2_100_000_000_000_000L

/** Index claims remain untrusted until matched against the raw previous transaction. */
internal data class OutputClaim(val txid: String, val index: Int, val value: Long, val height: Long)
internal data class VerifiedOutput(val claim: OutputClaim, val coinbase: Boolean)

internal object PreviousOutputVerifier {
    fun verify(claim: OutputClaim, raw: ByteArray, owner: TwistAddress, tip: Long): VerifiedOutput {
        require(claim.txid.matches(Regex("[0-9a-f]{64}")))
        require(claim.index >= 0 && claim.value in 1..MAX_WISPS)
        require(tip >= 0 && claim.height in 0..tip)
        require(raw.size in 10..1_000_000)
        // Bitcoinj supplies Bitcoin-compatible serialization and txid hashing, not address policy.
        val transaction = Transaction(MainNetParams.get(),raw)
        require(transaction.bitcoinSerialize().contentEquals(raw)) { "Non-canonical previous transaction" }
        transaction.verify()
        require(transaction.txId.toString() == claim.txid) { "Previous transaction ID mismatch" }
        require(claim.index < transaction.outputs.size)
        val output = transaction.getOutput(claim.index.toLong())
        require(output.value.value == claim.value) { "Previous output amount mismatch" }
        require(output.scriptBytes.contentEquals(owner.script)) { "Previous output is not owned by this address" }
        return VerifiedOutput(claim,transaction.isCoinBase)
    }
}

internal data class SpendPlan(val inputs: List<VerifiedOutput>, val amount: Long, val fee: Long, val change: Long, val estimatedVbytes: Long)

/** Conservative native-SegWit input size; final signing must check actual weight and fee. */
internal object SpendPlanner {
    /**
     * Smallest coins first (keeps the wallet tidy). If that would need more than maxInputs coins, the fewest large coins
     * that cover the payment are chosen instead and planned the same way, so the signer's re-plan of the chosen
     * inputs reproduces the identical plan.
     */
    fun plan(outputs: List<VerifiedOutput>, tip: Long, amount: Long, rateWispsPerVbyte: Long, recipientScriptBytes: Int, reservedInputs: Set<String> = emptySet(), inputVbytes: Long = 69, changeScriptBytes: Int = 22): SpendPlan {
        // Tidy mode (smallest first) only while it stays within 100 coins, so fees stay small (this matters on Bitcoin).
        try { return planSmallestFirst(outputs,tip,amount,rateWispsPerVbyte,recipientScriptBytes,reservedInputs,inputVbytes,changeScriptBytes,TIDY_LIMIT) }
        catch(error: IllegalArgumentException) {
            if(error.message != TOO_MANY_INPUTS) throw error
            val eligible=outputs.filter { "${it.claim.txid}:${it.claim.index}" !in reservedInputs && it.claim.height > 0 && (!it.coinbase || tip - it.claim.height + 1 >= 100) }
                .sortedWith(compareByDescending<VerifiedOutput> { it.claim.value }.thenBy { it.claim.txid }.thenBy { it.claim.index })
            val chosen=mutableListOf<VerifiedOutput>(); var total=0L
            for(output in eligible) {
                chosen+=output; total=Math.addExact(total,output.claim.value)
                // Enough once the payment and its fee are covered without a change output (the planner below then adds
                // change only if there is enough left over for it).
                val fee=Math.multiplyExact(11L + inputVbytes*chosen.size + 9L + recipientScriptBytes,rateWispsPerVbyte)
                if(total >= Math.addExact(amount,fee)) break
                require(chosen.size < maxInputs(inputVbytes)) { TOO_MANY_INPUTS }
            }
            return planSmallestFirst(chosen,tip,amount,rateWispsPerVbyte,recipientScriptBytes,reservedInputs,inputVbytes,changeScriptBytes,maxInputs(inputVbytes))
        }
    }
    const val TOO_MANY_INPUTS="Too many inputs for this send"
    private const val TIDY_LIMIT=100
    /**
     * Most coins one payment can spend. Not a coin rule: it keeps the signed transaction under 100 kB, the size nodes
     * accept as standard (about 600 SegWit coins, fewer for older key types).
     */
    fun maxInputs(inputVbytes: Long): Int = minOf(600,(90_000L/inputVbytes).toInt())
    private fun planSmallestFirst(outputs: List<VerifiedOutput>, tip: Long, amount: Long, rateWispsPerVbyte: Long, recipientScriptBytes: Int, reservedInputs: Set<String>, inputVbytes: Long, changeScriptBytes: Int, limit: Int): SpendPlan {
        require(inputVbytes in setOf(69L,149L,181L) && changeScriptBytes in setOf(22,25))
        require(tip >= 0 && amount in 1..MAX_WISPS)
        require(rateWispsPerVbyte in 1..10_000)
        val recipientDust = when (recipientScriptBytes) { 22 -> 294L; 23 -> 540L; 25 -> 546L; 34 -> 330L; else -> error("Unsupported recipient script") }
        require(amount >= recipientDust) { "Recipient amount is below dust policy" }
        require(outputs.size <= 5000)
        require(outputs.map { it.claim.txid to it.claim.index }.distinct().size == outputs.size) { "Duplicate output" }
        outputs.forEach { require(it.claim.value in 1..MAX_WISPS && it.claim.height in 0..tip) }
        val eligible = outputs.filter { "${it.claim.txid}:${it.claim.index}" !in reservedInputs && it.claim.height > 0 && (!it.coinbase || tip - it.claim.height + 1 >= 100) }
            .sortedWith(compareBy<VerifiedOutput> { it.claim.value }.thenBy { it.claim.txid }.thenBy { it.claim.index })
        val selected = mutableListOf<VerifiedOutput>()
        var total = 0L
        for (output in eligible) {
            selected += output
            require(selected.size <= minOf(limit,maxInputs(inputVbytes))) { TOO_MANY_INPUTS }
            total = Math.addExact(total,output.claim.value)
            require(total <= MAX_WISPS)
            // 11 includes SegWit overhead; 69 conservatively budgets each P2WPKH input.
            val base = 11L + inputVbytes * selected.size + 9L + recipientScriptBytes
            val withChange = base + 9 + changeScriptBytes
            val changeFee = Math.multiplyExact(withChange,rateWispsPerVbyte)
            val change = total - amount - changeFee
            if (change >= if(changeScriptBytes==22) 294 else 546) return SpendPlan(selected.toList(),amount,changeFee,change,withChange)
            val minimumFee = Math.multiplyExact(base,rateWispsPerVbyte)
            if (total >= Math.addExact(amount,minimumFee)) {
                return SpendPlan(selected.toList(),amount,total-amount,0,base)
            }
        }
        error("Insufficient confirmed mature funds including fee")
    }
}
