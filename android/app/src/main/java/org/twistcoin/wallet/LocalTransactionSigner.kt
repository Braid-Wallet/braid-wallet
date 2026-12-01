package org.twistcoin.wallet

import org.bitcoinj.core.*
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.Script
import org.bitcoinj.script.ScriptBuilder

/** Local-only construction. Keys and signed bytes are never logged or transmitted here. */
internal object LocalTransactionSigner {
    fun sign(plan: SpendPlan, recipient: TwistAddress, change: TwistAddress, keys: List<ECKey>, previous: Map<String,ByteArray>, tip: Long, rate: Long, reviewedInputSize: Long? = null): ByteArray {
        require(keys.size == plan.inputs.size && keys.isNotEmpty())
        val native=change.script.size==22
        require(native || change.script.size==25)
        val minimumInputSize=if(native) 69L else if(keys.all { it.isCompressed }) 149L else 181L
        val inputSize=reviewedInputSize ?: minimumInputSize
        require(inputSize>=minimumInputSize)
        val expected = SpendPlanner.plan(plan.inputs,tip,plan.amount,rate,recipient.script.size,inputVbytes=inputSize,changeScriptBytes=change.script.size)
        require(expected == plan) { "Spend review changed" }
        val params = MainNetParams.get()
        val transaction = Transaction(params)
        transaction.setVersion(2)
        plan.inputs.forEachIndexed { index, output ->
            val key = keys[index]
            require(key.hasPrivKey() && (!native || key.isCompressed))
            val ownedScript=if(native) ScriptBuilder.createP2WPKHOutputScript(key) else ScriptBuilder.createP2PKHOutputScript(Utils.sha256hash160(key.pubKey))
            if(!native) require(ownedScript.program.contentEquals(change.script))
            val owned = TwistAddress("",ownedScript.program,"Imported")
            val verified = PreviousOutputVerifier.verify(output.claim,previous[output.claim.txid] ?: error("Missing previous transaction"),owned,tip)
            require(verified == output)
            transaction.addInput(Sha256Hash.wrap(output.claim.txid),output.claim.index.toLong(),Script(byteArrayOf()))
        }
        transaction.addOutput(Coin.valueOf(plan.amount),Script(recipient.script))
        if (plan.change > 0) transaction.addOutput(Coin.valueOf(plan.change),Script(change.script))
        plan.inputs.forEachIndexed { index, output ->
            val key = keys[index]
            if(native) {
                val signature = transaction.calculateWitnessSignature(index,key,ScriptBuilder.createP2PKHOutputScript(Utils.sha256hash160(key.pubKey)),Coin.valueOf(output.claim.value),Transaction.SigHash.ALL,false)
                transaction.getInput(index.toLong()).witness = TransactionWitness.redeemP2WPKH(signature,key)
            } else {
                val signature=transaction.calculateSignature(index,key,ScriptBuilder.createP2PKHOutputScript(Utils.sha256hash160(key.pubKey)),Transaction.SigHash.ALL,false)
                transaction.getInput(index.toLong()).scriptSig=ScriptBuilder.createInputScript(signature,key)
            }
        }
        transaction.verify()
        require(transaction.vsize.toLong() <= plan.estimatedVbytes) { "Signed transaction exceeds reviewed fee estimate" }
        val total = plan.inputs.fold(0L) { sum, output -> Math.addExact(sum,output.claim.value) }
        require(total - transaction.outputSum.value == plan.fee)
        require(plan.fee >= Math.multiplyExact(transaction.vsize.toLong(),rate))
        plan.inputs.forEachIndexed { index, output ->
            transaction.getInput(index.toLong()).scriptSig.correctlySpends(transaction,index,
                transaction.getInput(index.toLong()).witness,Coin.valueOf(output.claim.value),
                if(native) ScriptBuilder.createP2WPKHOutputScript(keys[index]) else ScriptBuilder.createP2PKHOutputScript(Utils.sha256hash160(keys[index].pubKey)),Script.ALL_VERIFY_FLAGS)
        }
        return transaction.bitcoinSerialize()
    }
}

