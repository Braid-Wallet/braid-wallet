package org.twistcoin.wallet

import org.bitcoinj.core.*
import org.bitcoinj.core.listeners.DownloadProgressTracker
import org.bitcoinj.wallet.Wallet
import org.json.JSONArray
import java.io.File
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A live direct peer session holding only public scripts and public transactions. */
internal class DirectNodeSession private constructor(private val params: NetworkParameters,
    private val owners: List<TwistAddress>, directory: File, hosts: List<String>, port: Int,
    private val progress: (Int)->Unit) : AutoCloseable {
    private val publicCache=DirectPublicCache(directory,params,owners.map { it.script })
    private val cache=publicCache.open()
    private val store=cache.first
    private val wallet=cache.second
    private val chain=BlockChain(Context(params),wallet,store)
    private val peers=PeerGroup(params,chain)
    private var closed=false
    private var ready=false
    private lateinit var index: DirectWalletIndex
    private var snapshotHash: Sha256Hash?=null
    init {
        try {
            require(hosts.isNotEmpty() && port in 1..65535)
            peers.setUseLocalhostPeerWhenPossible(false)
            peers.setBloomFilteringEnabled(false)
            peers.setConnectTimeoutMillis(10_000)
            peers.setUserAgent("TwistWallet","0.2")
            hosts.forEach { host ->
                require(host.matches(Regex("[A-Za-z0-9.-]{1,253}")))
                InetAddress.getAllByName(host).forEach { peers.addAddress(PeerAddress(params,it,port)) }
            }
            peers.setMaxConnections(minOf(3,hosts.size))
            peers.addWallet(wallet)
            peers.setFastCatchupTimeSecs(0)
            val finished=CountDownLatch(1)
            peers.startBlockChainDownload(object: DownloadProgressTracker() {
                override fun progress(pct: Double, blocksSoFar: Int, date: java.util.Date) { progress(chain.bestChainHeight) }
                override fun doneDownload() { finished.countDown() }
            })
            peers.startAsync().get(15,TimeUnit.SECONDS)
            peers.waitForPeers(1).get(20,TimeUnit.SECONDS)
            require(peers.connectedPeers.all { it.peerVersionMessage.localServices and 9L == 9L }) { "Node cannot provide full witness blocks" }
            require(finished.await(180,TimeUnit.SECONDS)) { "Direct wallet synchronization timed out; public cache will be checked on retry" }
            require(chain.bestChainHeight > 0)
            awaitAdvertisedTip()
            refreshIndex()
            publicCache.save(wallet)
            ready=true
        } catch(error: Exception) { close(); throw error }
    }
    private fun awaitAdvertisedTip() {
        val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30)
        while(true) {
            val connected=peers.connectedPeers
            require(connected.isNotEmpty()) { "Node disconnected during synchronization" }
            // bitcoinj.bestHeight adds every one-block inventory announcement, including the
            // final catch-up inventory. It is an estimate, not an authoritative header height.
            val newest=connected.maxByOrNull { it.peerVersionMessage.bestHeight }!!
            if(newest.peerVersionMessage.bestHeight <= store.chainHead.height) return
            // A later connection can advertise a higher tip than the initial download peer.
            newest.startBlockChainDownload()
            require(System.nanoTime()<deadline) { "Public nodes have not finished synchronizing; refresh the wallet" }
            Thread.sleep(250)
        }
    }
    private fun refreshIndex() {
        val head=store.chainHead
        require(wallet.lastBlockSeenHash == head.header.hash && wallet.lastBlockSeenHeight == head.height) { "Public transaction scan is incomplete" }
        val copy=publicCache.clone(wallet)
        require(store.chainHead.header.hash == head.header.hash && copy.lastBlockSeenHash == head.header.hash) { "Chain changed during synchronization; refresh again" }
        val header=head.header.cloneAsHeader().bitcoinSerialize().hex()
        snapshotHash=head.header.hash
        index=DirectWalletIndex(DirectWalletSnapshot(DirectChainTip(head.height,head.header.hashAsString,peers.connectedPeers.first().peerVersionMessage.localServices),copy,header),owners,params.genesisBlock.hashAsString)
    }
    fun call(method: String, arguments: JSONArray): Any {
        check(!closed)
        require(store.chainHead.header.hash == snapshotHash) { "Chain changed; refresh the wallet" }
        require(peers.connectedPeers.isNotEmpty() && peers.connectedPeers.all { it.peerVersionMessage.bestHeight <= store.chainHead.height }) { "Node reports newer blocks; refresh the wallet" }
        return index.call(method,arguments)
    }
    /** Fetching a known public transaction can positively reconcile an earlier UNKNOWN Send. */
    fun observedTransaction(id: String): ByteArray {
        require(id.matches(Regex("[0-9a-f]{64}")))
        wallet.getTransaction(Sha256Hash.wrap(id))?.takeIf { it.confidence.confidenceType == TransactionConfidence.ConfidenceType.BUILDING }?.let { return it.bitcoinSerialize() }
        // A node answers "not found" for a transaction it received from us; bitcoinj reports that as a
        // cancelled future. That is "not observed here", never a reason to abandon the caller's coroutine.
        val tx=try { peers.connectedPeers.first().getPeerMempoolTransaction(Sha256Hash.wrap(id)).get(10,TimeUnit.SECONDS) }
            catch(notFound: java.util.concurrent.CancellationException) { throw IllegalStateException("Transaction not returned by node") }
            catch(timeout: java.util.concurrent.TimeoutException) { throw IllegalStateException("Transaction not returned by node") }
        require(tx.txId.toString() == id)
        return tx.bitcoinSerialize()
    }
    /** Sending bytes is not a confirmation. The caller persists UNKNOWN first and waits for positive observation. */
    fun transmit(raw: ByteArray) {
        require(raw.size in 10..100_000)
        val transaction=validatedBroadcastTransaction(params,raw)
        val peer=peers.connectedPeers.firstOrNull() ?: error("Node disconnected")
        peer.sendMessage(transaction).get(10,TimeUnit.SECONDS)
        peer.ping().get(10,TimeUnit.SECONDS)
    }
    override fun close() {
        if(closed) return
        closed=true
        try {
            try { peers.stopAsync().get(15,TimeUnit.SECONDS) } catch (_: Exception) { }
            // Keep consistent partial progress too: the next attempt resumes instead of re-downloading from genesis.
            // Only public scripts and public blocks are stored; open() re-verifies head/ledger agreement.
            if(wallet.lastBlockSeenHash != null && wallet.lastBlockSeenHash == store.chainHead.header.hash &&
                wallet.lastBlockSeenHeight == store.chainHead.height) {
                try { publicCache.save(wallet) } catch (_: Exception) { if(ready) throw IllegalStateException("Cannot save public synchronization cache") }
            }
        } finally { store.close() }
    }
    companion object {
        fun connect(owners: List<TwistAddress>,directory: File,progress: (Int)->Unit = {}): DirectNodeSession {
            val params=TwistMainNetParams()
            Context.propagate(Context(params))
            return DirectNodeSession(params,owners,directory,params.dnsSeeds.toList(),8433,progress)
        }
        internal fun connectForTest(params: NetworkParameters,owners: List<TwistAddress>,directory: File,
                                    host: String,port: Int): DirectNodeSession {
            Context.propagate(Context(params))
            return DirectNodeSession(params,owners,directory,listOf(host),port,{})
        }
    }
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 255) }


internal fun validatedBroadcastTransaction(params: NetworkParameters,raw: ByteArray): Transaction {
    require(raw.size in 10..100_000)
    val transaction=Transaction(params,raw)
    transaction.verify()
    require(transaction.bitcoinSerialize().contentEquals(raw))
    require(transaction.inputs.all { it.hasWitness() || it.scriptSig.program.isNotEmpty() }) { "Unsigned transaction" }
    return transaction
}
