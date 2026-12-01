package org.twistcoin.wallet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalSendsTest {
    @Test fun sentPaymentShowsAtOnceThenGivesWayToTheRealRow() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val old=HistoryItem("a".repeat(64),100,false,5,5_000L)
        val sent="b".repeat(64)
        LocalSends.record(context,"BTC",HistoryItem(sent,0,false,0,-12_345L,null,"bc1qexample",external=true))
        val shown=LocalSends.merge(context,"BTC",listOf(old))
        assertEquals(listOf(sent,old.txid),shown.map { it.txid })
        assertEquals(-12_345L,shown[0].netWisps)
        assertEquals(0L,shown[0].height)
        assertNotNull(shown[0].timestamp)
        // Other coins are not affected.
        assertEquals(listOf(old.txid),LocalSends.merge(context,"BCH",listOf(old)).map { it.txid })
        // Once the server lists it, only the real row is shown, and the local copy is forgotten.
        val real=HistoryItem(sent,0,false,0,-12_345L)
        assertEquals(listOf(sent,old.txid),LocalSends.merge(context,"BTC",listOf(real,old)).map { it.txid })
        assertEquals(listOf(old.txid),LocalSends.merge(context,"BTC",listOf(old)).map { it.txid })
    }
    @Test fun unknownOutcomeIsKeptUntilTheNetworkListsIt() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id="d".repeat(64)
        LocalSends.record(context,"BCH",HistoryItem(id,0,false,0,-5_000L,null,"bitcoincash:qexample",external=true,outcomeUnknown=true))
        assertTrue(LocalSends.merge(context,"BCH",emptyList()).single().outcomeUnknown)
        // The server's own row has no "unknown" flag: once listed, the warning goes.
        assertFalse(LocalSends.merge(context,"BCH",listOf(HistoryItem(id,0,false,0,-5_000L))).single().outcomeUnknown)
    }
    @Test fun mergeShowsAsAMoveWithTheAmount() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        LocalSends.record(context,"TWIST",HistoryItem("c".repeat(64),0,false,0,-34_266L,null,"Tsomething",external=false,moved=2_99965734L))
        val row=LocalSends.merge(context,"TWIST",emptyList()).single()
        assertEquals(2_99965734L,row.moved)
        assertEquals(false,row.external)
    }
}
