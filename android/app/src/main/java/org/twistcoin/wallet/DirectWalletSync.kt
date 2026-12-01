package org.twistcoin.wallet

import org.bitcoinj.core.*
import org.bitcoinj.core.listeners.DownloadProgressTracker
import org.bitcoinj.script.Script
import org.bitcoinj.store.MemoryBlockStore
import org.bitcoinj.wallet.Wallet
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal data class DirectWalletSnapshot(val tip: DirectChainTip, val wallet: Wallet, val header: String)

/** Public-only SPV experiment. Not yet the production Send backend. */
internal object DirectWalletSync {
    fun synchronize(scripts: List<ByteArray>, host: String = "node.twistcoin.org",
                    port: Int = 8433, progress: (Int) -> Unit = {}): DirectWalletSnapshot {
        require(scripts.size in 1..1000 && scripts.all { it.size in 2..10000 })
        require(host.matches(Regex("[A-Za-z0-9.-]{1,253}")) && port in 1..65535)
        val params=TwistMainNetParams()
        Context.propagate(Context(params))
        // An empty basic keychain has no seed/private keys. Only public output scripts enter this component.
        val wallet=Wallet.createBasic(params)
        require(wallet.keyChainGroupSize == 0)
        wallet.addWatchedScripts(scripts.map { Script(it,1786825636L) })
        val store=MemoryBlockStore(params)
        val chain=BlockChain(params,wallet,store)
        val peers=PeerGroup(params,chain)
        val finished=CountDownLatch(1)
        try {
            peers.setUseLocalhostPeerWhenPossible(false)
            peers.setRequiredServices(9) // Full blocks plus witness. Public nodes do not advertise Bloom or BIP157.
            peers.setBloomFilteringEnabled(false)
            peers.setConnectTimeoutMillis(10_000)
            peers.setUserAgent("TwistWallet","0.1")
            peers.addAddress(PeerAddress(params,InetAddress.getByName(host),port))
            peers.setMaxConnections(1)
            peers.addWallet(wallet)
            peers.setFastCatchupTimeSecs(0)
            peers.startAsync().get(15,TimeUnit.SECONDS)
            peers.waitForPeers(1).get(15,TimeUnit.SECONDS)
            peers.startBlockChainDownload(object: DownloadProgressTracker() {
                override fun progress(pct: Double, blocksSoFar: Int, date: java.util.Date) {
                    progress(chain.bestChainHeight)
                }
                override fun doneDownload() { finished.countDown() }
            })
            peers.downloadPeer.startBlockChainDownload()
            require(finished.await(180,TimeUnit.SECONDS)) { "Direct wallet synchronization timed out" }
            require(chain.bestChainHeight > 0) { "Peer supplied no TwistCoin chain" }
            val services=peers.connectedPeers.single().peerVersionMessage.localServices
            val header=store.chainHead.header.cloneAsHeader().bitcoinSerialize().joinToString("") { "%02x".format(it) }
            return DirectWalletSnapshot(DirectChainTip(store.chainHead.height,store.chainHead.header.hashAsString,services),wallet,header)
        } finally {
            peers.stopAsync().get(15,TimeUnit.SECONDS)
            store.close()
        }
    }
}
