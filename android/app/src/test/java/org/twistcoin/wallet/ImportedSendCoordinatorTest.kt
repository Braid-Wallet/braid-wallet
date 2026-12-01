package org.twistcoin.wallet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],shadows=[AtomicFileRenameShadow::class])
class ImportedSendCoordinatorTest {
    @Test fun revalidationRejectsChangedChainSpentInputAndWrongKeyAndReviewCannotRepeat() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=2 },true).use { key ->
            val owner=key.address(ImportedAddressKind.NATIVE)
            val entry=ImportedKeyEntry(owner.text,ImportedAddressKind.NATIVE)
            val raw="0100000001"+"00".repeat(32)+"ffffffff020101ffffffff01"+"102700000000000016"+owner.scriptHex+"00000000"
            val funding=Transaction(MainNetParams.get(),raw.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            var tip=200L; var spent=false
            val call: (String,JSONArray)->Any={ method,_ -> when(method) {
                "server.features" -> JSONObject().put("genesis_hash",ExplorerRepository.GENESIS).put("hash_function","sha256")
                "blockchain.headers.subscribe" -> JSONObject().put("height",tip).put("hex","00".repeat(80))
                "blockchain.scripthash.listunspent" -> if(spent) JSONArray() else JSONArray().put(JSONObject().put("tx_hash",funding.txId.toString()).put("tx_pos",0).put("value",10000).put("height",1))
                "blockchain.transaction.get" -> raw
                else -> error("Unexpected public request")
            } }
            val coordinator=ImportedSendCoordinator(context,call)
            val review=coordinator.prepare(entry,TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS),5000,2,1000)
            tip=199 // chain went backwards: a reorganisation always requires a new review
            assertThrows(IllegalArgumentException::class.java) { coordinator.revalidate(review,entry) }
            tip=201 // a newer block while the reviewed coin is still unspent is accepted
            coordinator.revalidate(review,entry)
            tip=200; spent=true
            assertThrows(IllegalArgumentException::class.java) { coordinator.revalidate(review,entry) }
            spent=false
            val previous=coordinator.revalidate(review,entry)
            ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=3 },true).use { wrong ->
                assertThrows(IllegalArgumentException::class.java) { coordinator.sign(review,entry,previous,wrong,1001) }
            }
            coordinator.sign(review,entry,previous,key,1001)
            assertThrows(IllegalArgumentException::class.java) { coordinator.sign(review,entry,previous,key,1002) }
            val expired=coordinator.prepare(entry,TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS),5000,2,1000)
            assertThrows(IllegalArgumentException::class.java) { coordinator.sign(expired,entry,previous,key,121001) }
        }
    }
}
