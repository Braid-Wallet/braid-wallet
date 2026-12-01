package org.twistcoin.wallet

import org.bitcoinj.core.*
import org.bitcoinj.script.Script
import org.bitcoinj.store.MemoryBlockStore
import org.bitcoinj.wallet.Wallet
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class DirectWalletIndexTest {
    @Test fun publicBlockProvesCoinbaseHistoryAndPreviousOutputWithoutPrivateKeys() {
        val params=TwistMainNetParams()
        val context=Context(params)
        Context.propagate(context)
        val owner=TwistAddress.parse("tw1q7mwuzflgsan89avf64xdl022s6k3u2ehqjsmr8")
        val wallet=Wallet.createBasic(params)
        wallet.addWatchedScripts(listOf(Script(owner.script,1786825636L)))
        val header="00200a206920dc32467f3a7d98a344b2f23d4e1886fa1ebe0b7259a14802010000000000ec68500298aa418c9b7fff7978c136b8b8dccb334c23e72171780ce4b19e54cc7be6806ae6cd011b68eeff05"
        val raw=javaClass.getResourceAsStream("/twist-mainnet-block1-tx.hex")!!.bufferedReader().use { it.readText().trim() }
        val bytes=(header+"01"+raw).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val block=params.defaultSerializer.makeBlock(bytes,0,bytes.size)
        val store=MemoryBlockStore(params)
        try {
            assertTrue(BlockChain(context,wallet,store).add(block))
            val snapshot=DirectWalletSnapshot(DirectChainTip(1,block.hashAsString,9),wallet,header)
            val index=DirectWalletIndex(snapshot,listOf(owner))
            val outputs=FulcrumSpendRepository(index::call).load(owner)
            assertEquals(1,outputs.outputs.size)
            assertEquals(2_000_000_000L,outputs.outputs.single().claim.value)
            assertTrue(outputs.outputs.single().coinbase)
            val history=index.call("blockchain.scripthash.get_history",JSONArray().put(owner.electrumHash)) as JSONArray
            assertEquals(1,history.length())
            assertEquals("cc549eb1e40c787121e7234c33cbdcb8b836c17879ff7f9b8c41aa98025068ec",history.getJSONObject(0).getString("tx_hash"))
            assertEquals(0,wallet.keyChainGroupSize)
            try { index.call("blockchain.transaction.broadcast",JSONArray()); fail("Read-only index broadcast") }
            catch (_: IllegalStateException) { }
        } finally { store.close() }
    }
}
