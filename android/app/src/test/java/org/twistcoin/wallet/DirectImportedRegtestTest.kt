package org.twistcoin.wallet

import java.io.File
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26],shadows=[AtomicFileRenameShadow::class])
class DirectImportedRegtestTest {
    @Test fun transmitsNativeAndBothLegacySignedFormatsToIsolatedPeer() {
        val fixturePath=System.getenv("TWIST_IMPORTED_FIXTURE"); assumeNotNull(fixturePath)
        val fixture=JSONObject(File(fixturePath!!).readText())
        require(fixture.getString("chain")=="regtest")
        val params=DirectRegtestNetworkTest.FixtureParams(fixture.getString("genesisHeader"))
        val items=fixture.getJSONArray("funding")
        val owners=(0 until items.length()).map { i ->
            val item=items.getJSONObject(i)
            ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=2 },item.getBoolean("compressed")).use { it.address(ImportedAddressKind.valueOf(item.getString("kind"))) }
        }
        DirectNodeSession.connectForTest(params,owners,File(fixture.getString("runtime"),"direct-imported-test"),"127.0.0.1",18644).use { connection ->
            for(i in owners.indices) {
                val signed=File(fixture.getString("runtime"),"imported-$i.hex").readText().trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val tx=validatedBroadcastTransaction(params,signed)
                assertEquals(i==0,tx.hasWitnesses())
                connection.transmit(signed)
            }
        }
    }
}
