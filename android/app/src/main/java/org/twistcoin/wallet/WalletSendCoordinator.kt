package org.twistcoin.wallet

import android.content.Context
import org.json.JSONArray
import java.math.BigDecimal

internal fun parseSendAmount(text: String): Long {
    val input=text.trim()
    require(input.matches(Regex("[0-9]{1,8}(\\.[0-9]{1,8})?"))) { "Enter an amount with at most eight decimal places" }
    val value=BigDecimal(input).movePointRight(8).longValueExact()
    require(value in 1..MAX_WISPS)
    return value
}

internal class PreparedSend(val plan: SpendPlan, val recipient: TwistAddress, val change: TwistAddress,
    val changeIndex: Int, val locations: Map<Pair<String,Int>,KeyLocation>, val tip: Long, val header: String,
    val rate: Long, val review: SendReview)

/** Serialized public preparation/revalidation. UI must request credentials and consume review before signing. */
internal class WalletSendCoordinator(private val context: Context, private val call: (String,JSONArray)->Any) {
    private class AccountScan(val outputs: List<VerifiedOutput>, val locations: Map<Pair<String,Int>,KeyLocation>, val tip: Long, val header: String)
    private fun scan(account: PublicWalletAccount): AccountScan {
        val store=AddressIndexStore(context,account.walletId)
        require(store.exists())
        val indices=store.read()
        require(!indices.discoveryRequired)
        require(indices.receive+indices.change > 0) { "Empty account" }
        val outputs=mutableListOf<VerifiedOutput>()
        val locations=mutableMapOf<Pair<String,Int>,KeyLocation>()
        var tip: Long?=null; var header: String?=null
        val started=System.nanoTime()
        for(branch in 0..1) for(index in 0 until if(branch==0) indices.receive else indices.change) {
            require(System.nanoTime()-started <= 60_000_000_000L) { "Account scan timed out" }
            val snapshot=FulcrumSpendRepository(call).load(account.address(branch,index))
            if(tip==null) { tip=snapshot.tip; header=snapshot.header }
            require(snapshot.tip==tip && snapshot.header==header) { "Chain changed during account scan" }
            require(outputs.size + snapshot.outputs.size <= 5000) { "Account output count exceeds the send limit" }
            snapshot.outputs.forEach { output ->
                val outpoint=output.claim.txid to output.claim.index
                require(!locations.containsKey(outpoint))
                locations[outpoint]=KeyLocation(branch,index); outputs+=output
            }
        }
        require(System.nanoTime()-started <= 60_000_000_000L) { "Account scan timed out" }
        return AccountScan(outputs,locations,tip ?: error("Empty account"),header!!)
    }
    /** amount null = Max: everything that fits in one payment (up to about 600 coins), no change. */
    private fun finish(account: PublicWalletAccount, scan: AccountScan, recipient: TwistAddress, amount: Long?, rate: Long, now: Long, only: List<VerifiedOutput>? = null): PreparedSend {
        val reserved=BroadcastJournal(context).reservedInputs()
        val plan=if(amount==null) ChainSpend.sendAllPlan(scan.outputs.filter { "${it.claim.txid}:${it.claim.index}" !in reserved },scan.tip,rate,recipient.script.size,69L,22)
            else SpendPlanner.plan(only ?: scan.outputs,scan.tip,amount,rate,recipient.script.size,reserved)
        val (changeIndex,change)=WalletAddressManager.reserve(context,account,1)
        val destination=TwistAddress.parse(recipient.text)
        require(destination.script.contentEquals(recipient.script))
        return PreparedSend(plan,destination,change,changeIndex,plan.inputs.associate { (it.claim.txid to it.claim.index) to scan.locations.getValue(it.claim.txid to it.claim.index) },scan.tip,scan.header,rate,SendReview(destination,change,plan,now))
    }
    /** What Max would send (public data only): everything that fits in one payment, less the fee. */
    @Synchronized fun maxAmount(account: PublicWalletAccount, recipientScriptBytes: Int, rate: Long): Long {
        val scan=scan(account)
        val reserved=BroadcastJournal(context).reservedInputs()
        return ChainSpend.sendAllPlan(scan.outputs.filter { "${it.claim.txid}:${it.claim.index}" !in reserved },scan.tip,rate,recipientScriptBytes,69L,22).amount
    }
    @Synchronized fun prepare(account: PublicWalletAccount, recipient: TwistAddress, amount: Long?, rate: Long, now: Long): PreparedSend =
        finish(account,scan(account),recipient,amount,rate,now)
    /** Merges up to about 600 of the smallest mature payments into one output at a fresh change address of this wallet. No change output. */
    @Synchronized fun prepareConsolidation(account: PublicWalletAccount, rate: Long, now: Long): PreparedSend {
        require(rate in 1..10_000)
        val scan=scan(account)
        val (_,destination)=WalletAddressManager.reserve(context,account,1)
        val (eligible,amount)=consolidationPlan(scan.outputs,scan.tip,rate,BroadcastJournal(context).reservedInputs(),destination.script.size)
        // Plan from the small payments being merged only, so larger coins are never pulled in.
        val prepared=finish(account,scan,destination,amount,rate,now,only=eligible)
        require(prepared.plan.inputs.size==eligible.size && prepared.plan.change==0L) { "Consolidation plan changed; try again" }
        return prepared
    }
    @Synchronized fun revalidate(prepared: PreparedSend, account: PublicWalletAccount): Map<String,ByteArray> {
        val previous=mutableMapOf<String,ByteArray>()
        val reserved=BroadcastJournal(context).reservedInputs()
        val started=System.nanoTime()
        var retainedBytes=0L
        var seenTip: Long?=null; var seenHeader: String?=null
        val byAddress=prepared.plan.inputs.groupBy { prepared.locations.getValue(it.claim.txid to it.claim.index) }
        for((location,outputs) in byAddress) {
            require(System.nanoTime()-started <= 60_000_000_000L) { "Send revalidation timed out" }
            val snapshot=FulcrumSpendRepository(call).load(account.address(location.branch,location.index))
            // New blocks since the review are fine as long as every reviewed coin is still unspent (checked below).
            // A lower tip, or a different block at the reviewed height, means a reorganisation: review again.
            require(snapshot.tip >= prepared.tip) { "Chain changed; review again" }
            if(snapshot.tip == prepared.tip) require(snapshot.header == prepared.header) { "Chain changed; review again" }
            if(seenTip == null) { seenTip=snapshot.tip; seenHeader=snapshot.header }
            require(snapshot.tip == seenTip && snapshot.header == seenHeader) { "Chain changed during check; try again" }
            for(output in outputs) {
                require("${output.claim.txid}:${output.claim.index}" !in reserved)
                require(output in snapshot.outputs) { "Input is no longer available; review again" }
                val id=output.claim.txid
                if(id !in previous) {
                    val raw=snapshot.previous.getValue(id)
                    retainedBytes+=raw.size
                    require(retainedBytes <= 8_000_000L) { "Selected transaction data exceeds the send limit" }
                    previous[id]=raw
                }
            }
        }
        val final=call("blockchain.headers.subscribe",JSONArray()) as org.json.JSONObject
        require(exactLong(final,"height")==(seenTip ?: prepared.tip) && final.getString("hex").equals(seenHeader ?: prepared.header,true)) { "Chain changed during check; try again" }
        require(System.nanoTime()-started <= 60_000_000_000L) { "Send revalidation timed out" }
        return previous.toMap()
    }
    fun signAfterUnlock(prepared: PreparedSend, previous: Map<String,ByteArray>, words: List<String>, descriptor: RecoveryDescriptor, now: Long, unlocked: Boolean): ByteArray {
        val plan=prepared.review.authorize(now,unlocked,prepared.recipient,prepared.change,prepared.plan)
        return WalletSpendSigner.sign(words,descriptor,plan,prepared.recipient,prepared.changeIndex,prepared.change,prepared.locations,previous,prepared.tip,prepared.rate)
    }
}


internal const val SMALL_PAYMENT_LIMIT=10_000_000_000L // 100 TWIST

/** Pure consolidation sizing: the smallest mature payments (up to about 600) and the amount that leaves exactly the fee and no change. */
internal fun consolidationPlan(outputs: List<VerifiedOutput>, tip: Long, rate: Long, reserved: Set<String>, destinationScriptBytes: Int): Pair<List<VerifiedOutput>,Long> {
    require(rate in 1..10_000)
    // Same eligibility and order as SpendPlanner, so the planner selects exactly these inputs.
    // Only small payments (under 100 TWIST, e.g. mining rewards) are merged; a large pot is never re-merged.
    // Small coins sort before large ones, so the planner still selects exactly this set.
    val eligible=outputs.filter { "${it.claim.txid}:${it.claim.index}" !in reserved && it.claim.height > 0 && (!it.coinbase || tip - it.claim.height + 1 >= 100) && it.claim.value < SMALL_PAYMENT_LIMIT }
        .sortedWith(compareBy<VerifiedOutput> { it.claim.value }.thenBy { it.claim.txid }.thenBy { it.claim.index })
        .take(SpendPlanner.maxInputs(69L))
    require(eligible.size >= 2) { "Nothing to consolidate" }
    val total=eligible.fold(0L) { sum,output -> Math.addExact(sum,output.claim.value) }
    val vbytes=11L + 69L*eligible.size + 9L + destinationScriptBytes
    val amount=total-Math.multiplyExact(vbytes,rate)
    require(amount > 0) { "Nothing to consolidate" }
    return eligible to amount
}
