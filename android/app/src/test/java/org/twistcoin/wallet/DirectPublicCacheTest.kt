package org.twistcoin.wallet

import org.bitcoinj.core.*
import org.bitcoinj.script.Script
import org.bitcoinj.wallet.Protos
import org.bitcoinj.wallet.WalletProtobufSerializer
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

class DirectPublicCacheTest {
    @get:Rule val temporary=TemporaryFolder()
    private val owner=TwistAddress.parse("tw1q7mwuzflgsan89avf64xdl022s6k3u2ehqjsmr8")
    private val header="00200a206920dc32467f3a7d98a344b2f23d4e1886fa1ebe0b7259a14802010000000000ec68500298aa418c9b7fff7978c136b8b8dccb334c23e72171780ce4b19e54cc7be6806ae6cd011b68eeff05"
    private fun params(): TwistMainNetParams = TwistMainNetParams().also { Context.propagate(Context(it)) }
    private fun block(params: TwistMainNetParams): Block {
        val tx=javaClass.getResourceAsStream("/twist-mainnet-block1-tx.hex")!!.bufferedReader().use { it.readText().trim() }
        val bytes=(header+"01"+tx).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return params.defaultSerializer.makeBlock(bytes,0,bytes.size)
    }
    @Test fun completePublicLedgerResumesWithExactHistoryAndNoKeys() {
        val params=params()
        val cache=DirectPublicCache(temporary.newFolder(),params,listOf(owner.script))
        val (store,wallet)=cache.open()
        assertTrue(BlockChain(Context(params),wallet,store).add(block(params)))
        cache.save(wallet)
        store.close()
        val (resumed,loaded)=cache.open()
        try {
            assertEquals(1,resumed.chainHead.height)
            assertEquals(resumed.chainHead.header.hash,loaded.lastBlockSeenHash)
            assertEquals(1,loaded.getTransactions(true).size)
            assertEquals(0,loaded.keyChainGroupSize)
            assertEquals(2_000_000_000L,loaded.getWatchedOutputs(false).single().value.value)
        } finally { resumed.close() }
    }
    @Test fun interruptedOrMismatchedPublicStateRebuildsWithoutTrustingPartialHistory() {
        for(mode in listOf("partial","corrupt","new-script","key-record")) {
            val params=params()
            val directory=temporary.newFolder()
            val cache=DirectPublicCache(directory,params,listOf(owner.script))
            val (store,wallet)=cache.open()
            assertTrue(BlockChain(Context(params),wallet,store).add(block(params)))
            cache.save(wallet)
            store.close()
            when(mode) {
                "partial" -> File(directory,"public-wallet.tmp").writeText("unfinished")
                "corrupt" -> File(directory,"public-wallet.pb").writeText("invalid")
                "key-record" -> {
                    val file=File(directory,"public-wallet.pb")
                    val proto=Protos.Wallet.parseFrom(file.readBytes()).toBuilder()
                    proto.addKey(Protos.Key.newBuilder().setType(Protos.Key.Type.ORIGINAL).build())
                    file.writeBytes(proto.build().toByteArray())
                }
            }
            val newCache=DirectPublicCache(directory,params,if(mode=="new-script") listOf(owner.script,byteArrayOf(0x51)) else listOf(owner.script))
            val (rebuilt,loaded)=newCache.open()
            try {
                assertEquals(0,rebuilt.chainHead.height)
                assertEquals(0,loaded.getTransactions(true).size)
                assertEquals(0,loaded.keyChainGroupSize)
            } finally { rebuilt.close() }
        }
    }
    @Test fun headerAheadOfWalletAfterCrashIsRebuilt() {
        val params=params()
        val directory=temporary.newFolder()
        val cache=DirectPublicCache(directory,params,listOf(owner.script))
        val (store,wallet)=cache.open()
        wallet.lastBlockSeenHash=store.chainHead.header.hash
        wallet.lastBlockSeenHeight=0
        cache.save(wallet)
        assertTrue(BlockChain(Context(params),wallet,store).add(block(params)))
        store.close() // Deliberately do not persist the advanced wallet.
        val (rebuilt,loaded)=cache.open()
        try { assertEquals(0,rebuilt.chainHead.height); assertTrue(loaded.getTransactions(true).isEmpty()) }
        finally { rebuilt.close() }
    }
}
