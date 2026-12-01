package org.twistcoin.wallet

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RepositoryLoadingTest {
    private val address = TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
    private val ids = (1..6).map { it.toString(16).padStart(64,'0') }
    private fun response(): JSONObject = JSONObject().apply {
        put("validateaddress", JSONObject().put("isvalid",true).put("scriptPubKey",address.scriptHex))
        put("electrumScripthash",address.electrumHash)
        put("txHistory",JSONObject().put("balanceSat",20_00000000L).put("txCount",6)
            .put("txids",JSONArray(ids)).put("blockHeightsByTxid",JSONObject().apply { ids.forEach { put(it,90) } }))
    }
    @Test fun detailsAreBoundedConcurrentAndKeepHistoryOrderDespitePartialFailure() = runBlocking {
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        val barrier = CountDownLatch(3)
        val repository = ExplorerRepository { path -> when {
            path == "/api/block/0" -> JSONObject().put("hash",ExplorerRepository.GENESIS)
            path == "/api/blocks/tip" -> JSONObject().put("height",100)
            path.startsWith("/api/address/") -> response()
            else -> {
                val current = active.incrementAndGet()
                maximum.updateAndGet { maxOf(it,current) }
                try {
                    barrier.countDown()
                    check(barrier.await(3,TimeUnit.SECONDS))
                    val id = path.substringAfterLast('/')
                    if (id == ids[1]) throw java.net.SocketTimeoutException()
                    JSONObject().put("txid",id).put("vin",JSONArray().put(JSONObject().put("coinbase","00")))
                } finally { active.decrementAndGet() }
            }
        } }
        val loaded = repository.load(address)
        assertEquals(3,maximum.get())
        assertEquals(ids,loaded.history.map { it.txid })
        assertNull(loaded.history[1].coinbase)
        assertTrue(loaded.history.first().coinbase!!)
        assertEquals(20_00000000L,loaded.confirmedWisps)
    }
    @Test fun invalidScriptDoesNotTriggerDetailRequests() = runBlocking {
        val details = AtomicInteger()
        val repository = ExplorerRepository { path -> when {
            path == "/api/block/0" -> JSONObject().put("hash",ExplorerRepository.GENESIS)
            path == "/api/blocks/tip" -> JSONObject().put("height",100)
            path.startsWith("/api/address/") -> response().apply { getJSONObject("validateaddress").put("scriptPubKey","wrong") }
            else -> { details.incrementAndGet(); JSONObject() }
        } }
        try { repository.load(address); fail("Expected validation failure") } catch (_: IllegalArgumentException) { }
        assertEquals(0,details.get())
    }
    @Test fun cancellationIsPropagatedInsteadOfBecomingMissingDetails() {
        assertThrows(CancellationException::class.java) {
            ExplorerRepository.parseSnapshot(address,response(),100,0) { throw CancellationException("cancelled") }
        }
    }
    @Test fun duplicateAndOutOfRangePagesAreRejectedBeforeDetails() {
        val duplicate = response().apply { getJSONObject("txHistory").put("txids",JSONArray().put(ids[0]).put(ids[0])) }
        var calls = 0
        assertThrows(IllegalArgumentException::class.java) {
            ExplorerRepository.parseSnapshot(address,duplicate,100,0) { calls++; JSONObject() }
        }
        assertEquals(0,calls)
        assertThrows(IllegalArgumentException::class.java) { ExplorerRepository.parseSnapshot(address,response(),100,1) }
        val last = response().apply { getJSONObject("txHistory").put("txids",JSONArray().put(ids.last())) }
        assertEquals(1,ExplorerRepository.parseSnapshot(address,last,100,5).history.size)
        val empty = response().apply { getJSONObject("txHistory").put("txids",JSONArray()) }
        assertTrue(ExplorerRepository.parseSnapshot(address,empty,100,10).history.isEmpty())
    }
    @Test fun oversizedPageAndFutureHeightAreRejected() {
        val huge = response().apply { getJSONObject("txHistory").put("txCount",11).put("txids",JSONArray((1..11).map { it.toString().padStart(64,'0') })) }
        assertThrows(IllegalArgumentException::class.java) { ExplorerRepository.parseSnapshot(address,huge,100,0) }
        val future = response().apply { getJSONObject("txHistory").getJSONObject("blockHeightsByTxid").put(ids.first(),101) }
        assertThrows(IllegalArgumentException::class.java) { ExplorerRepository.parseSnapshot(address,future,100,0) }
    }
}

