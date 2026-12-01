package org.twistcoin.wallet

import android.content.Context
import org.json.JSONArray

internal class ImportedSendCoordinator(private val context: Context,private val call: (String,JSONArray)->Any) {
    /** What Max would send from this key (public data only), less the fee. */
    fun maxAmount(entry: ImportedKeyEntry,recipientScriptBytes: Int,rate: Long): Long {
        val owner=TwistAddress.parse(entry.address)
        val snapshot=FulcrumSpendRepository(call).load(owner)
        val inputSize=if(entry.kind==ImportedAddressKind.NATIVE) 69L else 181L
        val reserved=BroadcastJournal(context).reservedInputs()
        return ChainSpend.sendAllPlan(snapshot.outputs.filter { "${it.claim.txid}:${it.claim.index}" !in reserved },snapshot.tip,rate,recipientScriptBytes,inputSize,owner.script.size).amount
    }
    /** amount null = Max: everything on the key that fits in one payment, no change. */
    fun prepare(entry: ImportedKeyEntry,recipient: TwistAddress,amount: Long?,rate: Long,now: Long): PreparedSend {
        val owner=TwistAddress.parse(entry.address)
        val snapshot=FulcrumSpendRepository(call).load(owner)
        val inputSize=if(entry.kind==ImportedAddressKind.NATIVE) 69L else 181L
        val reserved=BroadcastJournal(context).reservedInputs()
        val plan=if(amount==null) ChainSpend.sendAllPlan(snapshot.outputs.filter { "${it.claim.txid}:${it.claim.index}" !in reserved },snapshot.tip,rate,recipient.script.size,inputSize,owner.script.size)
            else SpendPlanner.plan(snapshot.outputs,snapshot.tip,amount,rate,recipient.script.size,reserved,inputSize,owner.script.size)
        return PreparedSend(plan,recipient,owner,0,emptyMap(),snapshot.tip,snapshot.header,rate,SendReview(recipient,owner,plan,now))
    }
    fun revalidate(review: PreparedSend,entry: ImportedKeyEntry): Map<String,ByteArray> {
        require(review.change.text==entry.address)
        val snapshot=FulcrumSpendRepository(call).load(TwistAddress.parse(entry.address))
        require(snapshot.tip>=review.tip) { "Chain changed; review again" }
        if(snapshot.tip==review.tip) require(snapshot.header==review.header) { "Chain changed; review again" }
        val reserved=BroadcastJournal(context).reservedInputs()
        review.plan.inputs.forEach { require(it in snapshot.outputs && "${it.claim.txid}:${it.claim.index}" !in reserved) }
        val previous=review.plan.inputs.map { it.claim.txid }.distinct().associateWith { snapshot.previous.getValue(it) }
        require(previous.values.sumOf { it.size.toLong() } <= 8_000_000L)
        val final=call("blockchain.headers.subscribe",JSONArray()) as org.json.JSONObject
        require(exactLong(final,"height")==snapshot.tip && final.getString("hex").equals(snapshot.header,true)) { "Chain changed during check; try again" }
        return previous
    }
    fun sign(review: PreparedSend,entry: ImportedKeyEntry,previous: Map<String,ByteArray>,key: ImportedPrivateKey,now: Long): ByteArray {
        require(key.address(entry.kind).text==entry.address && review.change.text==entry.address)
        val plan=review.review.authorize(now,true,review.recipient,review.change,review.plan)
        return key.withKey { ec -> LocalTransactionSigner.sign(plan,review.recipient,review.change,List(plan.inputs.size) { ec },previous,review.tip,review.rate,if(entry.kind==ImportedAddressKind.LEGACY) 181L else 69L) }
    }
}
