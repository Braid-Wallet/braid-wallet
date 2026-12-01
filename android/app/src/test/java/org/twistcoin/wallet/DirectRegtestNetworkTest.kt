package org.twistcoin.wallet

import org.bitcoinj.core.*
import org.bitcoinj.params.AbstractBitcoinNetParams
import org.bitcoinj.store.BlockStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.test.core.app.ApplicationProvider
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26],shadows=[AtomicFileRenameShadow::class])
class DirectRegtestNetworkTest {
    internal class FixtureParams(header: String): AbstractBitcoinNetParams() {
        init {
            id="org.twistcoin.disposable-regtest"
            packetMagic=0x476d7a51L; port=18644; interval=144; targetTimespan=17280
            maxTarget=Utils.decodeCompactBits(0x207fffff)
            addressHeader=65; p2shHeader=63; dumpedPrivateKeyHeader=193; segwitAddressHrp="tw"
            spendableCoinbaseDepth=100; subsidyDecreaseBlockCount=525600
            majorityWindow=1000; majorityEnforceBlockUpgrade=750; majorityRejectBlockOutdated=950
            dnsSeeds=emptyArray(); addrSeeds=intArrayOf()
            val bytes=header.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            genesisBlock=getDefaultSerializer().makeBlock(bytes,0,80)
            require(genesisBlock.hashAsString=="3d688f5f811fc9134951c610eb349d85b56f6c99da9e4c1e92c7db98854ef309")
        }
        override fun getGenesisBlock(): Block=genesisBlock
        override fun getPaymentProtocolId(): String="twist-regtest"
        override fun checkDifficultyTransitions(previous: StoredBlock,next: Block,store: BlockStore) {
            require(next.difficultyTarget==previous.header.difficultyTarget)
        }
    }
    @Test fun realDirectNodeReadSignJournalBroadcastAndSpentExclusion() {
        val fixturePath=System.getenv("TWIST_DIRECT_FIXTURE")
        assumeTrue(fixturePath != null)
        val fixture=JSONObject(File(fixturePath!!).readText())
        require(fixture.getString("chain")=="regtest")
        val params=FixtureParams(fixture.getString("genesisHeader"))
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val words=WalletEntropy.recoveryWords(ByteArray(32))
        val owner=WalletDerivation.address(words,8433,0,0)
        val recipient=WalletDerivation.address(words,8433,0,1)
        val change=WalletDerivation.address(words,8433,1,0)
        val owners=listOf(owner,recipient,change)
        val directory=File(fixture.getString("runtime"),"android-direct-cache")
        val genesis=params.genesisBlock.hashAsString
        val output=File(fixture.getString("runtime"),"direct-signed.hex")
        val phase=System.getenv("TWIST_DIRECT_PHASE") ?: "send"
        DirectNodeSession.connectForTest(params,owners,directory,"127.0.0.1",18644).use { connection ->
            val snapshot=FulcrumSpendRepository(connection::call,genesis).load(owner)
            if(phase=="confirm" || phase=="reorg") {
                assertEquals(if(phase=="reorg") 103L else 102L,snapshot.tip)
                assertTrue(snapshot.outputs.isEmpty())
                val received=FulcrumSpendRepository(connection::call,genesis).load(recipient)
                assertEquals(10_000L,received.outputs.single().claim.value)
                assertEquals(102L,received.outputs.single().claim.height)
                val changed=FulcrumSpendRepository(connection::call,genesis).load(change)
                assertTrue(changed.outputs.single().claim.value > 0)
                val signed=output.readText().chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val id=Transaction(params,signed).txId.toString()
                assertArrayEquals(signed,connection.observedTransaction(id))
                val evidence=if(phase=="reorg") "direct-reorg.json" else "direct-confirmed.json"
                File(fixture.getString("runtime"),evidence).writeText("{\"height\":${snapshot.tip},\"spentInputExcluded\":true,\"recipientAmount\":10000,\"changeFound\":true,\"confirmedRawMatchesSigned\":true}")
                return
            }
            assertEquals(101,snapshot.tip)
            assertEquals(1,snapshot.outputs.size)
            val plan=SpendPlanner.plan(snapshot.outputs,snapshot.tip,10_000,2,recipient.script.size)
            val signed=WalletSpendSigner.sign(words,RecoveryDescriptor(8433),plan,recipient,0,change,
                mapOf((plan.inputs.single().claim.txid to plan.inputs.single().claim.index) to KeyLocation(0,0)),snapshot.previous,snapshot.tip,2)
            val txid=Transaction(org.bitcoinj.params.MainNetParams.get(),signed).txId.toString()
            val journal=BroadcastJournal(context)
            journal.read() // Missing journal is valid; test context starts empty.
            val read: (String,JSONArray)->Any={ method,args ->
                if(method=="blockchain.transaction.broadcast") {
                    assertEquals(BroadcastStatus.UNKNOWN,journal.read()[txid])
                    assertTrue(journal.reservedInputs().contains("${plan.inputs.single().claim.txid}:${plan.inputs.single().claim.index}"))
                    connection.transmit(signed)
                    assertArrayEquals(signed,connection.observedTransaction(txid))
                    txid
                } else connection.call(method,args)
            }
            var observed=false
            try {
                assertEquals(txid,TransactionBroadcaster(journal,read,genesis).submit(signed,txid))
                observed=true
            } catch (_: java.util.concurrent.CancellationException) {
                // Modern Core can refuse an unannounced immediate getdata. Socket completion
                // remains UNKNOWN; the harness independently checks Core's mempool and mines it.
            }
            assertEquals(if(observed) BroadcastStatus.ACCEPTED else BroadcastStatus.UNKNOWN,journal.read()[txid])
            assertTrue(journal.reservedInputs().contains("${plan.inputs.single().claim.txid}:${plan.inputs.single().claim.index}"))
            output.writeText(signed.hex())
            File(fixture.getString("runtime"),"direct-broadcast.json").writeText("{\"txid\":\"$txid\",\"journalBeforeTransmission\":true,\"positiveNodeObservation\":$observed,\"inputReserved\":true,\"fee\":${plan.fee},\"disposableRegtest\":true}")
        }
    }
}

