package org.twistcoin.wallet

import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeNotNull
import org.json.JSONObject
import java.io.File

class ImportedSpendTest {
    private fun checkSpend(raw: ByteArray,kind: ImportedAddressKind,compressed: Boolean,tip: Long,height: Long): ByteArray {
        return ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=2 },compressed).use { key ->
            val owner=key.address(kind)
            val funding=Transaction(MainNetParams.get(),raw)
            val index=funding.outputs.indexOfFirst { it.scriptBytes.contentEquals(owner.script) }
            require(index>=0)
            val output=PreviousOutputVerifier.verify(OutputClaim(funding.txId.toString(),index,funding.outputs[index].value.value,height),raw,owner,tip)
            val size=if(kind==ImportedAddressKind.NATIVE) 69L else 181L
            val recipient=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
            val plan=SpendPlanner.plan(listOf(output),tip,5000,2,recipient.script.size,inputVbytes=size,changeScriptBytes=owner.script.size)
            val signed=key.withKey { LocalTransactionSigner.sign(plan,recipient,owner,listOf(it),mapOf(output.claim.txid to raw),tip,2,size) }
            val tx=Transaction(MainNetParams.get(),signed)
            assertEquals(kind==ImportedAddressKind.NATIVE,tx.hasWitnesses())
            assertArrayEquals(signed,validatedBroadcastTransaction(MainNetParams.get(),signed).bitcoinSerialize())
            assertEquals(plan.fee,output.claim.value-tx.outputSum.value)
            assertArrayEquals(owner.script,tx.outputs[1].scriptBytes)
            assertTrue(tx.vsize<=plan.estimatedVbytes)
            assertThrows(IllegalArgumentException::class.java) { key.withKey { LocalTransactionSigner.sign(plan.copy(fee=plan.fee+1),recipient,owner,listOf(it),mapOf(output.claim.txid to raw),tip,2,size) } }
            signed
        }
    }
    @Test fun nativeAndBothLegacyFormatsVerifySignaturesAndChange() {
        for((kind,compressed) in listOf(ImportedAddressKind.NATIVE to true,ImportedAddressKind.LEGACY to true,ImportedAddressKind.LEGACY to false)) {
            val owner=ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=2 },compressed).use { it.address(kind) }
            val hex="0100000001"+"00".repeat(32)+"ffffffff020101ffffffff01"+"1027000000000000"+"%02x".format(owner.script.size)+owner.scriptHex+"00000000"
            checkSpend(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),kind,compressed,200,1)
        }
    }
    @Test fun isolatedCoreFixturesProduceTransactionsForAcceptance() {
        val fixture=System.getenv("TWIST_IMPORTED_FIXTURE"); assumeNotNull(fixture)
        val document=JSONObject(File(fixture!!).readText())
        val items=document.getJSONArray("funding")
        for(i in 0 until items.length()) {
            val item=items.getJSONObject(i)
            val raw=item.getString("raw").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val signed=checkSpend(raw,ImportedAddressKind.valueOf(item.getString("kind")),item.getBoolean("compressed"),document.getLong("tip"),item.getLong("height"))
            File(document.getString("runtime"),"imported-$i.hex").writeText(signed.hex())
        }
    }
}

