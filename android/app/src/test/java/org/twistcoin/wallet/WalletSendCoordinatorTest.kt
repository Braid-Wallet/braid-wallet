package org.twistcoin.wallet
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.bitcoinj.core.Transaction
import org.bitcoinj.params.MainNetParams
import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],shadows=[AtomicFileRenameShadow::class])
class WalletSendCoordinatorTest {
    private val words=WalletEntropy.recoveryWords(ByteArray(32))
    private val descriptor=RecoveryDescriptor(8433)
    private val account=WalletDerivation.publicAccount(words,8433)
    private val owner=account.address(0,0)
    private val raw="0100000001"+"00".repeat(32)+"ffffffff020101ffffffff01"+"102700000000000016"+owner.scriptHex+"00000000"
    private fun bytes(hex: String)=hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val id=Transaction(MainNetParams.get(),bytes(raw)).txId.toString()
    private lateinit var context: Context
    private var spent=false
    @Before fun setup() {
        context=ApplicationProvider.getApplicationContext()
        val names=listOf("indices-${account.walletId}.json","broadcast-journal.json")
        names.flatMap { listOf(it,it+".bak",it+".new") }.forEach { File(context.noBackupFilesDir,it).delete() }
        WalletAddressManager.initialize(context,words,descriptor,false)
    }
    private fun call(method: String,params: JSONArray): Any = when(method) {
        "server.features" -> JSONObject().put("genesis_hash",ExplorerRepository.GENESIS).put("hash_function","sha256")
        "blockchain.headers.subscribe" -> JSONObject().put("height",200).put("hex","00".repeat(80))
        "blockchain.scripthash.listunspent" -> if(!spent && params.getString(0)==owner.electrumHash) JSONArray().put(JSONObject().put("tx_hash",id).put("tx_pos",0).put("value",10_000).put("height",1)) else JSONArray()
        "blockchain.transaction.get" -> raw
        "blockchain.transaction.broadcast" -> Transaction(MainNetParams.get(),bytes(params.getString(0))).txId.toString()
        else -> error("Unexpected request")
    }
    @Test fun preparesRevalidatesSignsAndSimulatesAcceptanceWithoutSecretsInNetworkRequests() {
        val service=WalletSendCoordinator(context,::call)
        val recipient=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        val prepared=service.prepare(account,recipient,5_000,2,1000)
        assertEquals(account.address(1,0).text,prepared.change.text)
        assertEquals(1,AddressIndexStore(context,account.walletId).read().change)
        val previous=service.revalidate(prepared,account)
        val signed=service.signAfterUnlock(prepared,previous,words,descriptor,2000,true)
        val transaction=Transaction(MainNetParams.get(),signed)
        assertArrayEquals(recipient.script,transaction.getOutput(0).scriptBytes)
        assertEquals(transaction.txId.toString(),TransactionBroadcaster(BroadcastJournal(context),::call).submit(signed,transaction.txId.toString()))
        assertThrows(IllegalStateException::class.java) { service.prepare(account,recipient,5_000,2,3000) }
    }
    @Test fun maxSendsWholeBalanceLessFeeWithNoChangeAndSigns() {
        val service=WalletSendCoordinator(context,::call)
        val recipient=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        val prepared=service.prepare(account,recipient,null,2,1000)
        assertEquals(0L,prepared.plan.change)
        assertEquals(10_000L,prepared.plan.amount+prepared.plan.fee)
        // The amount shown in the box before review is exactly what the review will send.
        assertEquals(prepared.plan.amount,service.maxAmount(account,recipient.script.size,2))
        val signed=service.signAfterUnlock(prepared,service.revalidate(prepared,account),words,descriptor,2000,true)
        val transaction=Transaction(MainNetParams.get(),signed)
        assertEquals(1,transaction.outputs.size)
        assertEquals(prepared.plan.amount,transaction.getOutput(0).value.value)
    }
    @Test fun mergingMoreThanAHundredCoinsSignsJournalsAndBroadcasts() {
        // One earlier transaction paying 150 small coins (0.0001 TWIST each) to this wallet.
        val many="0100000001"+"00".repeat(32)+"ffffffff020101ffffffff"+"96"+("102700000000000016"+owner.scriptHex).repeat(150)+"00000000"
        val manyId=Transaction(MainNetParams.get(),bytes(many)).txId.toString()
        val manyCall: (String,JSONArray)->Any = { method,params -> when(method) {
            "blockchain.scripthash.listunspent" -> if(params.getString(0)==owner.electrumHash)
                JSONArray().apply { repeat(150) { put(JSONObject().put("tx_hash",manyId).put("tx_pos",it).put("value",10_000).put("height",1)) } } else JSONArray()
            "blockchain.transaction.get" -> many
            else -> this@WalletSendCoordinatorTest.call(method,params)
        } }
        val service=WalletSendCoordinator(context,manyCall)
        val prepared=service.prepareConsolidation(account,1,1000)
        assertEquals(150,prepared.plan.inputs.size)
        val signed=service.signAfterUnlock(prepared,service.revalidate(prepared,account),words,descriptor,2000,true)
        val transaction=Transaction(MainNetParams.get(),signed)
        assertEquals(150,transaction.inputs.size)
        assertEquals(transaction.txId.toString(),TransactionBroadcaster(BroadcastJournal(context),manyCall).submit(signed,transaction.txId.toString()))
        assertEquals(150,BroadcastJournal(context).reservedInputs().size)
    }
    @Test fun sixHundredCoinMergeSignsOnASmallStack() {
        // Android background threads have far less stack than a desktop test; sign there to prove no deep nesting.
        val count=SpendPlanner.maxInputs(69L)
        val countHex="fd"+"%02x%02x".format(count and 255,count shr 8)
        val many="0100000001"+"00".repeat(32)+"ffffffff020101ffffffff"+countHex+("102700000000000016"+owner.scriptHex).repeat(count)+"00000000"
        val manyId=Transaction(MainNetParams.get(),bytes(many)).txId.toString()
        val manyCall: (String,JSONArray)->Any = { method,params -> when(method) {
            "blockchain.scripthash.listunspent" -> if(params.getString(0)==owner.electrumHash)
                JSONArray().apply { repeat(count) { put(JSONObject().put("tx_hash",manyId).put("tx_pos",it).put("value",10_000).put("height",1)) } } else JSONArray()
            "blockchain.transaction.get" -> many
            else -> this@WalletSendCoordinatorTest.call(method,params)
        } }
        val service=WalletSendCoordinator(context,manyCall)
        val prepared=service.prepareConsolidation(account,1,1000)
        assertEquals(count,prepared.plan.inputs.size)
        val previous=service.revalidate(prepared,account)
        var signed: ByteArray?=null; var failure: Throwable?=null
        val thread=Thread(null,{ try { signed=service.signAfterUnlock(prepared,previous,words,descriptor,2000,true) } catch(t: Throwable) { failure=t } },"small-stack",256*1024)
        thread.start(); thread.join()
        failure?.let { throw AssertionError("Signing failed on a small stack",it) }
        assertEquals(count,Transaction(MainNetParams.get(),signed!!).inputs.size)
    }
    @Test fun rejectsInputSpentAfterReview() {
        val service=WalletSendCoordinator(context,::call)
        val prepared=service.prepare(account,TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS),5_000,2,1000)
        spent=true
        assertThrows(IllegalArgumentException::class.java) { service.revalidate(prepared,account) }
    }
    @Test fun revalidationRetainsOnlySelectedPreviousTransactions() {
        val extra=raw.replace("1027000000000000","204e000000000000")
        val extraId=Transaction(MainNetParams.get(),bytes(extra)).txId.toString()
        val service=WalletSendCoordinator(context) { method,params ->
            when {
                method=="blockchain.scripthash.listunspent" && params.getString(0)==owner.electrumHash ->
                    JSONArray().put(JSONObject().put("tx_hash",id).put("tx_pos",0).put("value",10_000).put("height",1))
                        .put(JSONObject().put("tx_hash",extraId).put("tx_pos",0).put("value",20_000).put("height",1))
                method=="blockchain.transaction.get" -> if(params.getString(0)==extraId) extra else raw
                else -> call(method,params)
            }
        }
        val prepared=service.prepare(account,TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS),5_000,2,1000)
        assertEquals(1,prepared.plan.inputs.size)
        assertEquals(setOf(id),service.revalidate(prepared,account).keys)
    }
    @Test fun revalidationLoadsSharedAddressOnlyOnceForMultipleSelectedInputs() {
        val extra=raw.replace("1027000000000000","204e000000000000")
        val extraId=Transaction(MainNetParams.get(),bytes(extra)).txId.toString()
        var addressLoads=0
        val service=WalletSendCoordinator(context) { method,params ->
            when {
                method=="blockchain.scripthash.listunspent" && params.getString(0)==owner.electrumHash -> {
                    addressLoads++
                    JSONArray().put(JSONObject().put("tx_hash",id).put("tx_pos",0).put("value",10_000).put("height",1))
                        .put(JSONObject().put("tx_hash",extraId).put("tx_pos",0).put("value",20_000).put("height",1))
                }
                method=="blockchain.transaction.get" -> if(params.getString(0)==extraId) extra else raw
                else -> call(method,params)
            }
        }
        val prepared=service.prepare(account,TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS),25_000,2,1000)
        assertEquals(2,prepared.plan.inputs.size)
        addressLoads=0
        assertEquals(setOf(id,extraId),service.revalidate(prepared,account).keys)
        assertEquals(1,addressLoads)
    }
    @Test fun rejectsChainChangeAfterLastAddressSnapshotBeforeSigning() {
        var revalidating=false
        var headerReads=0
        val service=WalletSendCoordinator(context) { method,params ->
            if(revalidating && method=="blockchain.headers.subscribe" && ++headerReads==3)
                JSONObject().put("height",201).put("hex","11".repeat(80))
            else call(method,params)
        }
        val prepared=service.prepare(account,TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS),5_000,2,1000)
        revalidating=true
        assertThrows(IllegalArgumentException::class.java) { service.revalidate(prepared,account) }
        assertEquals(3,headerReads)
    }
    @Test fun scansAndSignsFundsBeyondOneHundredIssuedAddresses() {
        AddressIndexStore(context,account.walletId).save(AddressIndices(105,1,false))
        val late=account.address(0,104)
        val lateRaw=raw.replace(owner.scriptHex,late.scriptHex)
        val lateId=Transaction(MainNetParams.get(),bytes(lateRaw)).txId.toString()
        var loads=0
        val network: (String,JSONArray)->Any = { method,params ->
            when(method) {
                "blockchain.scripthash.listunspent" -> {
                    loads++
                    if(params.getString(0)==late.electrumHash) JSONArray().put(JSONObject().put("tx_hash",lateId).put("tx_pos",0).put("value",10_000).put("height",1)) else JSONArray()
                }
                "blockchain.transaction.get" -> lateRaw
                "blockchain.scripthash.get_history" -> if(params.getString(0)==late.electrumHash) JSONArray().put(JSONObject().put("tx_hash",lateId).put("height",1)) else JSONArray()
                else -> call(method,params)
            }
        }
        val overview=AccountOverviewRepository(context,network).load(account)
        assertEquals(10_000L,overview.available)
        assertEquals(listOf(lateId to 1L),overview.history)
        assertEquals(106,loads)
        loads=0
        val service=WalletSendCoordinator(context,network)
        val prepared=service.prepare(account,TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS),5_000,2,1000)
        assertEquals(106,loads)
        assertEquals(mapOf((lateId to 0) to KeyLocation(0,104)),prepared.locations)
        val signed=service.signAfterUnlock(prepared,service.revalidate(prepared,account),words,descriptor,2000,true)
        assertEquals(lateId,Transaction(MainNetParams.get(),signed).getInput(0).outpoint.hash.toString())
    }
}

