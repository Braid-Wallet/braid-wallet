package org.twistcoin.wallet

import org.junit.Test
import org.junit.Assert.*
import org.bitcoinj.crypto.MnemonicCode

class PortfolioTest {
    @Test fun overlappingOwnedWalletsCountAnOutputOnce() {
        val output=VerifiedOutput(OutputClaim("1".padStart(64,'0'),0,2000,1),false)
        val unique=uniquePortfolioOutputs(listOf(output,output))
        assertEquals(2000L,AccountOverview.summarize(200,unique,emptySet(),emptyList()).confirmed)
        assertThrows(IllegalArgumentException::class.java) { uniquePortfolioOutputs(listOf(output,output.copy(claim=output.claim.copy(value=3000)))) }
    }
    @Test fun displayCountsEachOwnedScriptOnceAndKeepsUnknownPendingUnknown() {
        val address=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        val first=WalletSnapshot(address,20_00000000L,null,emptyList(),0,35000,1,0)
        val total=portfolioDisplay(listOf(first,first))
        assertEquals(20_00000000L,total.confirmed)
        assertNull(total.pending)
        assertEquals(1,total.snapshots.size)
    }
    @Test fun displayAggregatesOwnedAddressesWithoutRequiringMatchingNodeScanTips() {
        val public=WalletDerivation.publicAccount(MnemonicCode.INSTANCE.toMnemonic(ByteArray(32)),8433)
        val a=WalletSnapshot(public.address(0,0),20_00000000L,0,emptyList(),0,35000,1,0)
        val b=WalletSnapshot(public.address(0,1),3_00000000L,0,emptyList(),0,35001,1,0)
        assertEquals(23_00000000L,portfolioDisplay(listOf(a,b,a)).confirmed)
        assertEquals(35001L,portfolioDisplay(listOf(a,b)).tip)
    }
    @Test fun currentPublicExplorerResponseLoadsWalletDisplayWithoutPeerSynchronization() {
        val fixture=org.json.JSONObject(javaClass.getResourceAsStream("/explorer-wallet-public.json")!!.bufferedReader().use { it.readText() })
        val repository=ExplorerRepository { path -> when {
            path=="/api/block/0" -> fixture.getJSONObject("genesis")
            path=="/api/blocks/tip" -> fixture.getJSONObject("tip")
            path.startsWith("/api/address/") -> fixture.getJSONObject("address")
            else -> throw java.io.IOException("Optional details unavailable")
        } }
        val address=TwistAddress.parse("tw1qz8kyd7zh6nlflcst970cpuawt4tn42zvsjtyne")
        val display=kotlinx.coroutines.runBlocking { loadPortfolioDisplay(listOf(address),repository) }
        assertEquals(20_00000000L,display.confirmed)
        assertEquals(1,display.history.size)
    }
    @Test fun failedDisplayLookupDoesNotPublishAZeroBalance() {
        val repository=ExplorerRepository { throw java.io.IOException("offline") }
        assertThrows(java.io.IOException::class.java) {
            kotlinx.coroutines.runBlocking { loadPortfolioDisplay(listOf(TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)),repository) }
        }
    }
    @Test fun publicAccountRoundTripPreservesBothBranchesAndRejectsPrivateExport() {
        val account=WalletDerivation.publicAccount(MnemonicCode.INSTANCE.toMnemonic(ByteArray(32)),8433)
        val encoded=account.encode()
        assertTrue(encoded.startsWith("xpub"))
        val restored=PublicWalletAccount.decode(encoded)
        assertEquals(account.walletId,restored.walletId)
        for(branch in 0..1) for(index in listOf(0,1,37)) assertEquals(account.address(branch,index).text,restored.address(branch,index).text)
        assertThrows(IllegalArgumentException::class.java) { PublicWalletAccount.decode(encoded.replaceFirst("xpub","xprv")) }
    }
    @Test fun missingInputMetadataDoesNotInventIncomingPayment() {
        val json=org.json.JSONObject(javaClass.getResourceAsStream("/mining-reward.json")!!.bufferedReader().use { it.readText() })
        val item=HistoryItem(json.getString("txid"),90,null,11)
        val address=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        assertEquals(20_00000000L,transactionSummary(item,json,address).netWisps)
        json.getJSONArray("vin").getJSONObject(0).remove("coinbase")
        assertNull(transactionSummary(item,json,address).netWisps)
    }
    @Test fun activityRowsNameTheOtherSideInPlainWords() {
        val json=org.json.JSONObject(javaClass.getResourceAsStream("/mining-reward.json")!!.bufferedReader().use { it.readText() })
        val item=HistoryItem(json.getString("txid"),90,null,11)
        val summary=transactionSummary(item,json,TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS))
        assertEquals(TwistAddress.EXAMPLE_ADDRESS,summary.toAddress)
        assertEquals("Mining reward to Savings",transactionTitle(summary,"Savings"))
        assertEquals("Mining reward",transactionTitle(summary,null))
        assertEquals("Sent to Savings",transactionTitle(HistoryItem("a".repeat(64),5,false,1,-1_00000142L),"Savings"))
        assertEquals("Moved to Change 14",transactionTitle(HistoryItem("b".repeat(64),5,false,1,-142L),"Change 14"))
        assertEquals("Received in Rig B",transactionTitle(HistoryItem("c".repeat(64),5,false,1,5_00000000L),"Rig B"))
        assertEquals("Transaction",transactionTitle(HistoryItem("d".repeat(64),5,false,1,null),"Rig B"))
    }
    @Test fun mergeShowsAmountMovedNotJustTheFee() {
        val json=org.json.JSONObject(javaClass.getResourceAsStream("/mining-reward.json")!!.bufferedReader().use { it.readText() })
        val own=TwistAddress.EXAMPLE_ADDRESS
        val ownScript=TwistAddress.parse(own).scriptHex
        val inputs=org.json.JSONArray()
        repeat(3) { n -> inputs.put(org.json.JSONObject().put("txid",(n+1).toString().repeat(64)).put("vout",0).put("value","1.00000000")
            .put("scriptSig",org.json.JSONObject().put("address",own).put("hex","00"))) }
        json.put("vin",inputs)
        json.put("vout",org.json.JSONArray().put(org.json.JSONObject().put("value","2.99965734").put("n",0)
            .put("scriptPubKey",org.json.JSONObject().put("hex",ownScript).put("address",own))))
        val merged=transactionSummary(HistoryItem(json.getString("txid"),0,null,0),json,TwistAddress.parse(own))
        assertEquals(-34_266L,merged.netWisps)
        assertEquals(false,merged.external)
        assertEquals(2_99965734L,merged.moved)
        assertEquals("Moved to Main",transactionTitle(merged,"Main",merged.external))
        // Same inputs, but most of it paid to someone else: a send, with no "moved" amount.
        val other="1".repeat(40)
        json.put("vout",org.json.JSONArray().put(org.json.JSONObject().put("value","2.99965734").put("n",0)
            .put("scriptPubKey",org.json.JSONObject().put("hex","0014$other"))))
        val sent=transactionSummary(HistoryItem(json.getString("txid"),0,null,0),json,TwistAddress.parse(own))
        assertEquals(true,sent.external)
        assertNull(sent.moved)
        assertEquals("Sent",transactionTitle(sent,null,sent.external))
    }
    @Test fun unconfirmedTransactionsSortFirst() {
        val public=WalletDerivation.publicAccount(MnemonicCode.INSTANCE.toMnemonic(ByteArray(32)),8433)
        val a=WalletSnapshot(public.address(0,0),20_00000000L,0,listOf(HistoryItem("a".repeat(64),35000,true,10),HistoryItem("c".repeat(64),0,false,0)),2,35009,1,0)
        val b=WalletSnapshot(public.address(0,1),3_00000000L,0,listOf(HistoryItem("b".repeat(64),35005,true,5)),1,35009,1,0)
        assertEquals(listOf("c".repeat(64),"b".repeat(64),"a".repeat(64)),portfolioDisplay(listOf(a,b)).history.map { it.first })
    }

    @Test fun chainBalanceTakesOffSendsAndWordsPendingClearly() {
        fun snap(c: Long, u: Long) = ChainSnapshot(Chain.BCH, c, u, emptyList(), emptyList(), 0, 0, 1, 0)
        val sending = snap(6_302_389, -100_228)
        assertEquals(6_202_161L, sending.shown)
        assertEquals("0.00100228 BCH being sent, not confirmed yet", sending.pendingText)
        val arriving = snap(0, 23_220)
        assertEquals(0L, arriving.shown)
        assertEquals("+0.0002322 BCH arriving, not confirmed yet", arriving.pendingText)
        assertNull(snap(5, 0).pendingText)
    }
}
