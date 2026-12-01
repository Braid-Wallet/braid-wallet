package org.twistcoin.wallet

import android.content.Context
import org.bitcoinj.core.Coin
import org.bitcoinj.core.ECKey
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.Utils
import org.bitcoinj.crypto.TransactionSignature
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.Script
import org.bitcoinj.script.ScriptBuilder
import org.json.JSONArray

/** A reviewed Bitcoin / Bitcoin Cash payment. Single use, expires after two minutes. Public data only. */
internal data class ChainReview(val chain: Chain, val recipient: TwistAddress, val plan: SpendPlan, val change: TwistAddress,
    val changeIndex: Int, val locations: Map<String,Pair<Int,Int>>, val rate: Long, val tip: Long, val createdAt: Long)

internal data class ChainSendResult(val txid: String, val confirmed: Boolean, val rejected: Boolean = false)

internal object ChainSpend {
    const val REVIEW_LIFETIME_MS=120_000L
    fun inputVbytes(chain: Chain) = if(chain==Chain.BTC) 69L else 149L
    fun changeBytes(chain: Chain) = if(chain==Chain.BTC) 22 else 25
    fun outputKey(o: VerifiedOutput) = "${o.claim.txid}:${o.claim.index}"
    const val HIGH_RATE=200L
    /** Warn on the review when the fee rate is unusually high or the fee is over 5% of the amount sent. */
    fun feeLooksHigh(review: ChainReview) = review.rate>HIGH_RATE || review.plan.fee*20>review.plan.amount

    /** Fee suggestions in sat/vB from the server (target 6 blocks = Standard, 2 blocks = Priority). Bitcoin Cash: 1 sat/byte. */
    fun feeRates(chain: Chain, call: (String,JSONArray)->Any): Pair<Long,Long> {
        if(chain==Chain.BCH) return 1L to 2L
        fun rate(target: Int): Long? = runCatching { (call("blockchain.estimatefee",JSONArray().put(target)) as Number).toDouble() }.getOrNull()
            ?.takeIf { it>0 }?.let { Math.ceil(it*100_000_000.0/1000.0).toLong().coerceIn(1,1000) }
        val standard=rate(6) ?: 2L; val priority=maxOf(rate(2) ?: standard*2,standard)
        return standard to priority
    }

    /** Collects the wallet's confirmed coins (each re-checked against its raw previous transaction) and plans the payment. */
    /**
     * The most that can be sent to one recipient with no change: every confirmed coin (the largest, if more than fit in one payment)
     * minus the fee for exactly those inputs and one output. Uses the planner's own size formula, so the plan matches.
     */
    fun maxSendable(coins: List<VerifiedOutput>, tip: Long, rate: Long, recipientScriptBytes: Int, inputVbytes: Long): Long =
        sendAllPlan(coins,tip,rate,recipientScriptBytes,inputVbytes,if(recipientScriptBytes==22) 22 else 25).amount

    /**
     * Plan for "send everything": the largest confirmed coins (as many as fit in one payment) that are each worth more than the fee to spend them
     * (tiny coins would only lower the amount), one output, no change. Built directly, then checked to be exactly what
     * the planner produces for those coins, because the signer re-plans from the inputs and must get the same answer.
     */
    fun sendAllPlan(coins: List<VerifiedOutput>, tip: Long, rate: Long, recipientScriptBytes: Int, inputVbytes: Long, changeScriptBytes: Int): SpendPlan {
        val chosen=coins.filter { it.claim.height>0 && it.claim.height<=tip && (!it.coinbase || tip-it.claim.height+1>=100) && it.claim.value>inputVbytes*rate }
            .sortedByDescending { it.claim.value }.take(SpendPlanner.maxInputs(inputVbytes))
        require(chosen.isNotEmpty()) { "Insufficient confirmed mature funds including fee" }
        val total=chosen.fold(0L) { sum,o -> Math.addExact(sum,o.claim.value) }
        val vbytes=11L+inputVbytes*chosen.size+9L+recipientScriptBytes
        val fee=Math.multiplyExact(vbytes,rate)
        require(total>fee) { "Insufficient confirmed mature funds including fee" }
        val plan=SpendPlanner.plan(chosen,tip,total-fee,rate,recipientScriptBytes,inputVbytes=inputVbytes,changeScriptBytes=changeScriptBytes)
        require(plan.change==0L && plan.fee==fee && plan.inputs.size==chosen.size) { "Could not plan sending everything; enter an amount instead" }
        return plan
    }

    /** amount null = send everything (no change back). */
    fun prepare(context: Context, chain: Chain, recipient: TwistAddress, amount: Long?, rate: Long, now: Long): ChainReview {
        val account=ChainAccountStore(context).read(chain) ?: error("${chain.title} is not set up yet")
        return ChainNetwork.read(chain) { call ->
            val snapshot=ChainScanner.scan(account,call,ChainReceiveIndex.issued(context,chain),details=false)
            val coins=collect(chain,account,snapshot,call)
            val plan=if(amount==null) sendAllPlan(coins.first,coins.second,rate,recipient.script.size,inputVbytes(chain),changeBytes(chain))
                else SpendPlanner.plan(coins.first,coins.second,amount,rate,recipient.script.size,inputVbytes=inputVbytes(chain),changeScriptBytes=changeBytes(chain))
            ChainReview(chain,recipient,plan,account.address(1,snapshot.nextChange),snapshot.nextChange,coins.third,rate,coins.second,now)
        }
    }
    /** Returns (verified outputs, tip, location of each output in the wallet). */
    private fun collect(chain: Chain, account: ChainAccount, snapshot: ChainSnapshot, call: (String,JSONArray)->Any): Triple<List<VerifiedOutput>,Long,Map<String,Pair<Int,Int>>> {
        val header=call("blockchain.headers.subscribe",JSONArray()) as org.json.JSONObject
        val tip=exactLong(header,"height"); require(tip>0)
        // Only addresses holding confirmed coins can pay (coins not yet in a block are never spent), and they are all asked
        // about together, with every previous transaction fetched in one batch, instead of one address at a time.
        val rows=snapshot.addresses.filter { it.confirmed>0 }
        val owners=rows.map { account.address(it.branch,it.index) }
        val lists=ChainNetwork.many(call,"blockchain.scripthash.listunspent",owners.map { JSONArray().put(it.electrumHash) })
        val claims=lists.map { claimsOf(it as JSONArray,tip) }
        val previous=ChainNetwork.transactions(call,claims.flatten().filter { it.height>0 }.map { it.txid })
        val outputs=mutableListOf<VerifiedOutput>(); val where=HashMap<String,Pair<Int,Int>>()
        rows.forEachIndexed { k,row ->
            verifiedOutputs(claims[k],previous,owners[k],tip).forEach { outputs+=it; where[outputKey(it)]=row.branch to row.index }
        }
        return Triple(outputs,tip,where)
    }
    private fun claimsOf(entries: JSONArray, tip: Long): List<OutputClaim> {
        require(entries.length()<=5000) { "Too many outputs for this request" }
        return (0 until entries.length()).map { i ->
            val json=entries.getJSONObject(i)
            OutputClaim(json.getString("tx_hash"),Math.toIntExact(exactLong(json,"tx_pos")),exactLong(json,"value"),exactLong(json,"height")).also { claim ->
                require(claim.txid.matches(Regex("[0-9a-f]{64}")) && claim.index>=0 && claim.value in 1..MAX_WISPS && claim.height in 0..tip) }
        }
    }
    /** Confirmed coins checked against the transactions that created them; CashToken outputs are skipped, never spent. */
    private fun verifiedOutputs(claims: List<OutputClaim>, previous: Map<String,ByteArray>, owner: TwistAddress, tip: Long): List<VerifiedOutput> {
        val outputs=mutableListOf<VerifiedOutput>()
        for(claim in claims) {
            if(claim.height<=0) continue
            val raw=previous.getValue(claim.txid)
            val script=Transaction(MainNetParams.get(),raw).outputs.getOrNull(claim.index)?.scriptBytes ?: continue
            if(script.isNotEmpty() && script[0]==0xef.toByte()) continue
            outputs+=PreviousOutputVerifier.verify(claim,raw,owner,tip)
        }
        return outputs
    }

    /**
     * Like FulcrumSpendRepository.load, but Bitcoin Cash outputs that carry CashTokens (script starting 0xef) are skipped
     * instead of failing, so a token sent to the wallet cannot block payments, and tokens are never spent by accident.
     */
    fun loadSpendable(call: (String,JSONArray)->Any, owner: TwistAddress): SpendSnapshot {
        val header=call("blockchain.headers.subscribe",JSONArray()) as org.json.JSONObject
        val tip=exactLong(header,"height"); require(tip>0)
        val entries=call("blockchain.scripthash.listunspent",JSONArray().put(owner.electrumHash)) as JSONArray
        require(entries.length()<=5000) { "Too many outputs for this request" }
        val outputs=mutableListOf<VerifiedOutput>()
        val claims=(0 until entries.length()).map { i ->
            val json=entries.getJSONObject(i)
            OutputClaim(json.getString("tx_hash"),Math.toIntExact(exactLong(json,"tx_pos")),exactLong(json,"value"),exactLong(json,"height")).also { claim ->
                require(claim.txid.matches(Regex("[0-9a-f]{64}")) && claim.index>=0 && claim.value in 1..MAX_WISPS && claim.height in 0..tip) }
        }
        // All previous transactions are fetched together (an old paper wallet can hold hundreds of small spam payments).
        val previous=HashMap(ChainNetwork.transactions(call,claims.filter { it.height>0 }.map { it.txid }))
        for(claim in claims) {
            if(claim.height<=0) continue
            val raw=previous.getValue(claim.txid)
            val previousTx=Transaction(MainNetParams.get(),raw)
            val script=previousTx.outputs.getOrNull(claim.index)?.scriptBytes ?: continue
            if(script.isNotEmpty() && script[0]==0xef.toByte()) continue
            outputs+=PreviousOutputVerifier.verify(claim,raw,owner,tip)
        }
        return SpendSnapshot(tip,outputs,previous,header.getString("hex").lowercase())
    }

    /**
     * Node messages that mean "this transaction was refused and is not in my mempool". Anything else (busy, timeout,
     * unknown wording) is treated as unknown, so the app never says "not sent" about a payment that might be out there.
     */
    private val REFUSALS=listOf("min relay fee","insufficient fee","mempool min fee","bad-txns","mandatory-script-verify-flag",
        "non-mandatory-script-verify-flag","dust","txn-mempool-conflict","missing inputs","missingorspent","too-long-mempool-chain",
        "scriptsig","tx-size","absurdly-high-fee","max-fee-exceeded","non-final","non-bip68-final")
    fun definiteRefusal(detail: String) = detail.isNotBlank() && REFUSALS.any { it in detail } && "already" !in detail

    /** Broadcasts signed bytes once. From here the payment may be on the network: never throws, never retries. */
    fun broadcast(context: Context, chain: Chain, signed: ByteArray, call: (String,JSONArray)->Any, shown: HistoryItem?=null): ChainSendResult {
        val txid=Transaction(MainNetParams.get(),signed).txId.toString()
        val hex=signed.joinToString("") { "%02x".format(it.toInt() and 255) }
        // From here on the payment may be on the network: never throw, never retry; report what is known.
        val result=try {
            if((call("blockchain.transaction.broadcast",JSONArray().put(hex)) as String)==txid) ChainSendResult(txid,true) else ChainSendResult(txid,false)
        } catch(error: Exception) {
            // true = server has it; false = server answered "unknown transaction"; null = no clear answer (connection trouble).
            val known: Boolean? = try { (call("blockchain.transaction.get",JSONArray().put(txid).put(false)) as String).isNotEmpty() }
                catch(lookup: ServerRejected) { false }
                catch(lookup: Exception) { null }
            when {
                known==true -> ChainSendResult(txid,true)
                error is ServerRejected && definiteRefusal(error.detail) && known==false -> ChainSendResult(txid,false,rejected=true)
                else -> ChainSendResult(txid,false)
            }
        }
        if(!result.rejected) runCatching { ChainPending.record(context,chain,txid) }
        if(!result.rejected && shown!=null) runCatching { LocalSends.record(context,chain.name,shown.copy(txid=txid,outcomeUnknown=!result.confirmed)) }
        runCatching { ChainCache.markStale(context,chain) }
        return result
    }

    /** Re-checks every reviewed coin is still unspent and unchanged, signs locally and broadcasts. Never retries automatically. */
    fun signAndSend(context: Context, review: ChainReview, words: List<String>, now: Long): ChainSendResult {
        require(now-review.createdAt in 0..REVIEW_LIFETIME_MS) { "The review expired after 2 minutes" }
        val chain=review.chain
        val account=ChainAccountStore(context).read(chain) ?: error("${chain.title} is not set up yet")
        require(account.address(1,review.changeIndex).text==review.change.text) { "Change address changed" }
        return ChainNetwork.withServer(chain) { call ->
            val previous=HashMap<String,ByteArray>(); var tip=review.tip
            review.plan.inputs.groupBy { review.locations.getValue(outputKey(it)) }.forEach { (location,inputs) ->
                val spend=loadSpendable(call,account.address(location.first,location.second))
                require(spend.tip>=review.tip) { "Chain changed; review again" }
                tip=maxOf(tip,spend.tip)
                inputs.forEach { input -> require(spend.outputs.any { it==input }) { "A reviewed coin is no longer available; review again" } }
                previous.putAll(spend.previous)
            }
            val keys=review.plan.inputs.map { input -> val (branch,index)=review.locations.getValue(outputKey(input))
                ChainAccount.withSigningKey(chain,words,branch,index) { ECKey.fromPrivate(it.privKeyBytes,true) } }
            val signed=try {
                if(chain==Chain.BTC) LocalTransactionSigner.sign(review.plan,review.recipient,review.change,keys,previous,tip,review.rate)
                else BchSigner.sign(review.plan,review.recipient,review.change,keys,previous,tip,review.rate)
            } finally { /* keys go out of scope here; bitcoinj keeps them as BigInteger, which cannot be wiped */ }
            val own=runCatching { ChainCache.read(context,chain)?.addresses?.any { it.address.text==review.recipient.text } }.getOrNull()==true
            val spent=review.plan.amount+review.plan.fee
            broadcast(context,chain,signed,call,HistoryItem("",0,false,0,if(own) -review.plan.fee else -spent,null,review.recipient.text,
                external=!own,moved=if(own) review.plan.amount else null))
        }
    }
}


/** Bitcoin Cash signing: P2PKH inputs, BIP143-style digest with SIGHASH_ALL|FORKID (0x41), checked against real network signatures in tests. */
internal object BchSigner {
    const val SIGHASH_ALL_FORKID: Byte = 0x41
    fun digest(transaction: Transaction, index: Int, scriptCode: ByteArray, value: Long): Sha256Hash =
        transaction.hashForWitnessSignature(index,scriptCode,Coin.valueOf(value),SIGHASH_ALL_FORKID)

    fun sign(plan: SpendPlan, recipient: TwistAddress, change: TwistAddress, keys: List<ECKey>, previous: Map<String,ByteArray>, tip: Long, rate: Long): ByteArray {
        require(keys.size==plan.inputs.size && keys.isNotEmpty() && change.script.size==25)
        val expected=SpendPlanner.plan(plan.inputs,tip,plan.amount,rate,recipient.script.size,inputVbytes=149,changeScriptBytes=25)
        require(expected==plan) { "Spend review changed" }
        val transaction=Transaction(MainNetParams.get())
        transaction.setVersion(2)
        plan.inputs.forEachIndexed { index,output ->
            val key=keys[index]
            require(key.hasPrivKey() && key.isCompressed)
            val owned=TwistAddress("",ChainAddress.p2pkh(Utils.sha256hash160(key.pubKey)),"Legacy")
            require(PreviousOutputVerifier.verify(output.claim,previous[output.claim.txid] ?: error("Missing previous transaction"),owned,tip)==output)
            transaction.addInput(Sha256Hash.wrap(output.claim.txid),output.claim.index.toLong(),Script(byteArrayOf()))
        }
        transaction.addOutput(Coin.valueOf(plan.amount),Script(recipient.script))
        if(plan.change>0) transaction.addOutput(Coin.valueOf(plan.change),Script(change.script))
        plan.inputs.forEachIndexed { index,output ->
            val key=keys[index]
            val scriptCode=ChainAddress.p2pkh(Utils.sha256hash160(key.pubKey))
            val hash=digest(transaction,index,scriptCode,output.claim.value)
            val ecdsa=key.sign(hash)
            require(key.verify(hash,ecdsa))
            val signature=TransactionSignature(ecdsa.r,ecdsa.s,SIGHASH_ALL_FORKID.toInt())
            transaction.getInput(index.toLong()).scriptSig=ScriptBuilder().data(signature.encodeToBitcoin()).data(key.pubKey).build()
        }
        val bytes=transaction.bitcoinSerialize()
        require(!transaction.hasWitnesses())
        require(bytes.size.toLong()<=plan.estimatedVbytes) { "Signed transaction exceeds reviewed fee estimate" }
        val total=plan.inputs.fold(0L) { sum,output -> Math.addExact(sum,output.claim.value) }
        require(total-transaction.outputSum.value==plan.fee)
        require(plan.fee>=Math.multiplyExact(bytes.size.toLong(),rate))
        // Re-verify each signature from the serialized transaction against its digest.
        val parsed=Transaction(MainNetParams.get(),bytes)
        plan.inputs.forEachIndexed { index,output ->
            val chunks=parsed.getInput(index.toLong()).scriptSig.chunks
            require(chunks.size==2)
            val sig=chunks[0].data!!; val pub=chunks[1].data!!
            require(sig.last()==SIGHASH_ALL_FORKID)
            require(ECKey.verify(digest(parsed,index,ChainAddress.p2pkh(Utils.sha256hash160(pub)),output.claim.value).bytes,
                ECKey.ECDSASignature.decodeFromDER(sig.copyOf(sig.size-1)),pub))
        }
        return bytes
    }
}

/** Recently broadcast transaction IDs per chain (public), so the coin page can say a send is on its way. */
/**
 * Payments sent from this phone, shown in Activity the moment they are broadcast, before the server lists them.
 * Each one disappears from here as soon as the real history includes it (or after a day). Public data only.
 * key = "TWIST", "BTC" or "BCH".
 */
internal object LocalSends {
    private const val PREFS="local-sends"
    private const val KEEP_MS=24*60*60_000L
    /** Bumped on every change, so screens showing Activity redraw at once. */
    val version=androidx.compose.runtime.mutableIntStateOf(0)
    fun record(context: Context, key: String, item: HistoryItem) {
        val json=org.json.JSONObject().put("txid",item.txid).put("net",item.netWisps ?: org.json.JSONObject.NULL)
            .put("to",item.toAddress ?: org.json.JSONObject.NULL).put("ext",item.external ?: org.json.JSONObject.NULL)
            .put("mv",item.moved ?: org.json.JSONObject.NULL).put("unk",item.outcomeUnknown).put("at",System.currentTimeMillis())
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString("$key:${item.txid}",json.toString()).apply()
        context.getSharedPreferences(PREFS+"-last",Context.MODE_PRIVATE).edit().putLong(key,System.currentTimeMillis()).apply()
        // Sends run on a background thread: change the counter in its own snapshot so it is applied (and screens told) at once.
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { version.intValue++ }
    }
    /** True if this phone sent a payment of this coin ("TWIST", "BTC", "BCH") at or after [since] (milliseconds). */
    fun sentSince(context: Context, key: String, since: Long): Boolean =
        context.getSharedPreferences(PREFS+"-last",Context.MODE_PRIVATE).getLong(key,0L)>=since
    /** The history with this phone's not-yet-listed sends added at the top (newest first). */
    fun merge(context: Context, key: String, history: List<HistoryItem>): List<HistoryItem> {
        version.intValue
        val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        val now=System.currentTimeMillis()
        val known=history.map { it.txid }.toSet()
        val stale=mutableListOf<String>()
        val local=prefs.all.filterKeys { it.startsWith("$key:") }.mapNotNull { (k,v) ->
            val json=runCatching { org.json.JSONObject(v as String) }.getOrNull() ?: run { stale+=k; return@mapNotNull null }
            val at=json.optLong("at")
            val txid=json.optString("txid")
            if(txid in known || now-at !in 0..KEEP_MS || !txid.matches(Regex("[0-9a-f]{64}"))) { stale+=k; return@mapNotNull null }
            at to HistoryItem(txid,0,false,0,if(json.isNull("net")) null else json.getLong("net"),at/1000,
                if(json.isNull("to")) null else json.getString("to"),if(json.isNull("ext")) null else json.getBoolean("ext"),
                if(json.isNull("mv")) null else json.getLong("mv"),json.optBoolean("unk",false))
        }.sortedByDescending { it.first }.map { it.second }
        if(stale.isNotEmpty()) prefs.edit().apply { stale.forEach { remove(it) } }.apply()
        return if(local.isEmpty()) history else local+history
    }
}

internal object ChainPending {
    fun record(context: Context, chain: Chain, txid: String) {
        context.getSharedPreferences("chain-pending",Context.MODE_PRIVATE).edit().putLong("${chain.name}:$txid",System.currentTimeMillis()).apply()
    }
    /** True when this phone sent a payment on the chain within the last [millis] (it may still be confirming). */
    fun recent(context: Context, chain: Chain, millis: Long, now: Long=System.currentTimeMillis()) =
        context.getSharedPreferences("chain-pending",Context.MODE_PRIVATE).all.any { (k,v) -> k.startsWith("${chain.name}:") && v is Long && now-v in 0..millis }
    /** True for a payment this phone sent (so it is not announced again as new activity). */
    fun sentHere(context: Context, chain: Chain, txid: String) =
        context.getSharedPreferences("chain-pending",Context.MODE_PRIVATE).contains("${chain.name}:$txid")
}
