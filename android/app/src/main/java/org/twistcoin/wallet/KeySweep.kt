package org.twistcoin.wallet

import android.content.Context
import org.bitcoinj.core.Base58
import org.bitcoinj.core.Coin
import org.bitcoinj.core.ECKey
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionWitness
import org.bitcoinj.core.Utils
import org.bitcoinj.crypto.TransactionSignature
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.Script
import org.bitcoinj.script.ScriptBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger

/**
 * A Bitcoin / Bitcoin Cash private key (WIF, e.g. from a paper wallet) held in memory only, for a one-off sweep into
 * this wallet. Never stored, logged or shown; close() wipes it. Errors never include key material.
 */
internal class SweepKey private constructor(private val secret: ByteArray, val compressed: Boolean) : AutoCloseable {
    private var closed=false
    companion object {
        /** Mainnet WIF version byte, shared by Bitcoin and Bitcoin Cash. */
        const val WIF_VERSION=0x80
        fun parse(input: String): SweepKey {
            val text=input.trim()
            require(text.length in 50..53) { "Enter a complete private key (it starts with 5, K or L)." }
            val decoded=try { Base58.decodeChecked(text) } catch(error: Exception) { throw IllegalArgumentException("This private key has a typo or is incomplete (checksum failed).") }
            try {
                if((decoded[0].toInt() and 255)==ImportedPrivateKey.WIF_VERSION) throw IllegalArgumentException("This is a TwistCoin key. Import it from the TwistCoin Receive screen instead.")
                require((decoded[0].toInt() and 255)==WIF_VERSION && decoded.size in 33..34) { "This is not a Bitcoin or Bitcoin Cash private key." }
                require(decoded.size==33 || decoded[33]==1.toByte()) { "This private key is not valid." }
                val bytes=decoded.copyOfRange(1,33)
                try {
                    val scalar=BigInteger(1,bytes)
                    require(scalar>BigInteger.ONE && scalar<ECKey.CURVE.n) { "This private key is not valid." }
                    return SweepKey(bytes.copyOf(),decoded.size==34)
                } finally { bytes.fill(0) }
            } finally { decoded.fill(0) }
        }
        /** For keys decrypted from this phone's key store. Copies, then wipes, the given bytes. */
        fun fromBytes(bytes: ByteArray, compressed: Boolean): SweepKey {
            try {
                require(bytes.size==32)
                val scalar=BigInteger(1,bytes)
                require(scalar>BigInteger.ONE && scalar<ECKey.CURVE.n) { "This private key is not valid." }
                return SweepKey(bytes.copyOf(),compressed)
            } finally { bytes.fill(0) }
        }
    }
    @Synchronized fun <T> withKey(action: (ECKey)->T): T { check(!closed); return action(ECKey.fromPrivate(secret,compressed)) }
    @Synchronized fun secretCopy(): ByteArray { check(!closed); return secret.copyOf() }
    /** The key in the usual written form (WIF, starts with 5, K or L), for showing as a backup. */
    @Synchronized fun toWif(): String {
        check(!closed)
        val payload=if(compressed) secret+byteArrayOf(1) else secret.copyOf()
        try { return Base58.encodeChecked(WIF_VERSION,payload) } finally { payload.fill(0) }
    }
    /** Public key hash: identifies the key and its addresses without the secret. */
    fun hash160(): ByteArray = withKey { Utils.sha256hash160(it.pubKey) }
    @Synchronized override fun close() { secret.fill(0); closed=true }

    /** Every address this key can hold coins at on the chain, with the size its input adds to a payment. */
    fun sources(chain: Chain): List<SweepSource> = keySources(chain,hash160(),compressed)
}

/** The addresses one key controls on a chain, worked out from its public key hash alone (no secret needed). */
internal fun keySources(chain: Chain, hash: ByteArray, compressed: Boolean): List<SweepSource> {
    require(hash.size==20)
    val p2pkh=ChainAddress.p2pkh(hash)
    val legacySize=if(compressed) 149L else 181L
    return when(chain) {
        Chain.BCH -> listOf(SweepSource(TwistAddress(CashAddr.encode(0,hash),p2pkh,"Legacy"),SweepScript.P2PKH,legacySize))
        Chain.BTC -> buildList {
            add(SweepSource(TwistAddress(Base58.encodeChecked(0,hash),p2pkh,"Legacy"),SweepScript.P2PKH,legacySize))
            if(compressed) { val script=byteArrayOf(0,0x14)+hash
                add(SweepSource(TwistAddress(ChainAddress.fromScript(Chain.BTC,script)!!,script,"Native SegWit"),SweepScript.P2WPKH,69L)) }
        }
    }
}

internal enum class SweepScript { P2PKH, P2WPKH }
internal data class SweepSource(val address: TwistAddress, val script: SweepScript, val inputVbytes: Long)
internal data class SweepCoin(val output: VerifiedOutput, val source: SweepSource)

/** What a key holds on one chain: spendable (confirmed) coins plus any amount still waiting for confirmation. */
internal data class SweepFound(val chain: Chain, val coins: List<SweepCoin>, val confirmed: Long, val unconfirmed: Long, val tip: Long)

/** One reviewed sweep: every listed coin to one address of this wallet, no change. */
internal data class SweepPlan(val chain: Chain, val coins: List<SweepCoin>, val destination: TwistAddress, val amount: Long, val fee: Long,
    val estimatedVbytes: Long, val rate: Long, val tip: Long, val createdAt: Long)

internal object KeySweep {
    val MAX_INPUTS=SpendPlanner.maxInputs(181L)
    /** The sweep destination must be one of this wallet's first receiving addresses. */
    const val DESTINATION_SEARCH=500

    /** Looks up the key's coins on one chain. Public data only; the key itself never leaves the phone. */
    fun find(chain: Chain, sources: List<SweepSource>, call: (String,JSONArray)->Any): SweepFound {
        val coins=mutableListOf<SweepCoin>(); var tip=0L; var confirmed=0L; var unconfirmed=0L
        for(source in sources) {
            val spend=ChainSpend.loadSpendable(call,source.address)
            tip=maxOf(tip,spend.tip)
            spend.outputs.forEach { coins+=SweepCoin(it,source); confirmed=Math.addExact(confirmed,it.claim.value) }
            val balance=call("blockchain.scripthash.get_balance",JSONArray().put(source.address.electrumHash)) as JSONObject
            unconfirmed=Math.addExact(unconfirmed,exactLong(balance,"unconfirmed"))
        }
        return SweepFound(chain,coins,confirmed,unconfirmed,tip)
    }

    fun estimateVbytes(chain: Chain, coins: List<SweepCoin>, destinationScriptBytes: Int): Long {
        val segwit=coins.any { it.source.script==SweepScript.P2WPKH }
        return (if(segwit) 11L else 10L) + coins.sumOf { it.source.inputVbytes } + 9L + destinationScriptBytes
    }

    fun plan(found: SweepFound, destination: TwistAddress, rate: Long, now: Long): SweepPlan {
        require(rate in 1..1000)
        val coins=found.coins.filter { !it.output.coinbase || found.tip-it.output.claim.height+1>=100 }
            .sortedByDescending { it.output.claim.value }.take(MAX_INPUTS)
        require(coins.isNotEmpty()) { "Nothing confirmed to sweep yet" }
        val total=coins.fold(0L) { sum,c -> Math.addExact(sum,c.output.claim.value) }
        val vbytes=estimateVbytes(found.chain,coins,destination.script.size)
        val fee=Math.multiplyExact(vbytes,rate)
        val dust=if(destination.script.size==22) 294L else 546L
        require(total-fee>=dust) { "The amount on this key is too small to cover the network fee" }
        return SweepPlan(found.chain,coins,destination,total-fee,fee,vbytes,rate,found.tip,now)
    }

    /** Builds and signs the sweep, then checks every signature and the fee before returning the bytes. */
    fun sign(plan: SweepPlan, key: ECKey, previous: Map<String,ByteArray>): ByteArray =
        signOutputs(plan.chain,plan.coins,listOf(plan.destination.script to plan.amount),plan.fee,plan.estimatedVbytes,plan.rate,plan.tip,key,previous)

    /**
     * Signs coins held by one key (any mix of its P2PKH / P2WPKH addresses) paying exactly the given outputs, in order.
     * Checks ownership against the raw previous transactions, the size against the reviewed estimate, the fee, the
     * outputs, and re-verifies every signature from the serialized bytes. Shared by sweep and imported-key Send.
     */
    fun signOutputs(chain: Chain, coins: List<SweepCoin>, outputs: List<Pair<ByteArray,Long>>, fee: Long, estimatedVbytes: Long,
                    rate: Long, tip: Long, key: ECKey, previous: Map<String,ByteArray>): ByteArray {
        require(key.hasPrivKey() && coins.isNotEmpty() && outputs.isNotEmpty())
        outputs.forEach { (_,value) -> require(value in 1..MAX_WISPS) }
        val hash=Utils.sha256hash160(key.pubKey)
        val transaction=Transaction(MainNetParams.get())
        transaction.setVersion(2)
        coins.forEach { coin ->
            require(coin.source.address.script.contentEquals(when(coin.source.script) {
                SweepScript.P2PKH -> ChainAddress.p2pkh(hash)
                SweepScript.P2WPKH -> { require(key.isCompressed); ScriptBuilder.createP2WPKHOutputScript(key).program }
            })) { "Key does not own this coin" }
            require(chain==Chain.BTC || coin.source.script==SweepScript.P2PKH)
            val raw=previous[coin.output.claim.txid] ?: error("Missing previous transaction")
            require(PreviousOutputVerifier.verify(coin.output.claim,raw,coin.source.address,tip)==coin.output)
            transaction.addInput(Sha256Hash.wrap(coin.output.claim.txid),coin.output.claim.index.toLong(),Script(byteArrayOf()))
        }
        outputs.forEach { (script,value) -> transaction.addOutput(Coin.valueOf(value),Script(script)) }
        val p2pkhScript=ScriptBuilder.createP2PKHOutputScript(hash)
        coins.forEachIndexed { index,coin ->
            val input=transaction.getInput(index.toLong())
            val value=Coin.valueOf(coin.output.claim.value)
            when {
                chain==Chain.BCH -> {
                    val digest=BchSigner.digest(transaction,index,p2pkhScript.program,coin.output.claim.value)
                    val ecdsa=key.sign(digest); require(key.verify(digest,ecdsa))
                    val signature=TransactionSignature(ecdsa.r,ecdsa.s,BchSigner.SIGHASH_ALL_FORKID.toInt())
                    input.scriptSig=ScriptBuilder().data(signature.encodeToBitcoin()).data(key.pubKey).build()
                }
                coin.source.script==SweepScript.P2WPKH -> {
                    val signature=transaction.calculateWitnessSignature(index,key,p2pkhScript,value,Transaction.SigHash.ALL,false)
                    input.witness=TransactionWitness.redeemP2WPKH(signature,key)
                }
                else -> {
                    val signature=transaction.calculateSignature(index,key,p2pkhScript,Transaction.SigHash.ALL,false)
                    input.scriptSig=ScriptBuilder.createInputScript(signature,key)
                }
            }
        }
        transaction.verify()
        val size=if(chain==Chain.BTC) transaction.vsize.toLong() else transaction.bitcoinSerialize().size.toLong()
        require(size<=estimatedVbytes) { "Signed sweep exceeds the reviewed fee estimate" }
        val total=coins.fold(0L) { sum,c -> Math.addExact(sum,c.output.claim.value) }
        require(total-transaction.outputSum.value==fee && fee>=Math.multiplyExact(size,rate))
        require(transaction.outputs.size==outputs.size && outputs.indices.all { i ->
            transaction.getOutput(i.toLong()).scriptBytes.contentEquals(outputs[i].first) && transaction.getOutput(i.toLong()).value.value==outputs[i].second })
        // Check every signature again from the serialized bytes.
        val bytes=transaction.bitcoinSerialize()
        val parsed=Transaction(MainNetParams.get(),bytes)
        coins.forEachIndexed { index,coin ->
            val input=parsed.getInput(index.toLong())
            if(chain==Chain.BCH) {
                require(!parsed.hasWitnesses())
                val chunks=input.scriptSig.chunks; require(chunks.size==2)
                val sig=chunks[0].data!!; val pub=chunks[1].data!!
                require(sig.last()==BchSigner.SIGHASH_ALL_FORKID && pub.contentEquals(key.pubKey))
                require(ECKey.verify(BchSigner.digest(parsed,index,p2pkhScript.program,coin.output.claim.value).bytes,
                    ECKey.ECDSASignature.decodeFromDER(sig.copyOf(sig.size-1)),pub))
            } else input.scriptSig.correctlySpends(parsed,index,input.witness,Coin.valueOf(coin.output.claim.value),
                Script(coin.source.address.script),Script.ALL_VERIFY_FLAGS)
        }
        return bytes
    }

    /**
     * Re-checks the reviewed coins are unchanged, signs and broadcasts. One attempt only; the outcome rules are the same
     * as a normal Send (Sent / Not sent on a clear refusal / unknown, never retried).
     */
    fun sweep(context: Context, plan: SweepPlan, sweepKey: SweepKey, now: Long): ChainSendResult {
        require(now-plan.createdAt in 0..ChainSpend.REVIEW_LIFETIME_MS) { "The review expired after 2 minutes" }
        val account=ChainAccountStore(context).read(plan.chain) ?: error("${plan.chain.title} is not set up yet")
        require((0..DESTINATION_SEARCH).any { account.address(0,it).text==plan.destination.text }) { "Destination is not this wallet" }
        return ChainNetwork.withServer(plan.chain) { call ->
            val previous=HashMap<String,ByteArray>()
            plan.coins.groupBy { it.source }.forEach { (source,coins) ->
                val spend=ChainSpend.loadSpendable(call,source.address)
                require(spend.tip>=plan.tip) { "Chain changed; check the key again" }
                coins.forEach { coin -> require(spend.outputs.any { it==coin.output }) { "The key's balance changed; check it again" } }
                previous.putAll(spend.previous)
            }
            val signed=sweepKey.withKey { key -> sign(plan,key,previous) }
            ChainSpend.broadcast(context,plan.chain,signed,call,HistoryItem("",0,false,0,plan.amount,null,plan.destination.text))
        }
    }
}
