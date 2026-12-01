package org.twistcoin.wallet

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.util.concurrent.locks.ReentrantLock

/** Direct public nodes are the default. A user-saved TLS indexer is an optional alternate backend. */
internal object WalletNetwork {
    private const val WATCH_BLOCK=20
    private val monitor=ReentrantLock()
    fun <T> useImported(context: Context,address: TwistAddress,progress: (Int)->Unit={},action: (WalletConnection)->T): T {
        check(monitor.tryLock()) { "Another wallet network operation is running" }
        try {
            FulcrumSettings(context).read()?.let { endpoint ->
                return FulcrumConnection.connect(endpoint).use { connection ->
                    action(WalletConnection(connection::call,{ raw -> connection.call("blockchain.transaction.broadcast",JSONArray().put(raw.hex())) as String }))
                }
            }
            val directory=File(context.noBackupFilesDir,"direct-imported-${address.electrumHash}")
            return DirectNodeSession.connect(listOf(address),directory,progress).use { direct ->
                val call: (String,JSONArray)->Any={ method,args ->
                    if(method=="blockchain.transaction.get") {
                        try { direct.call(method,args) } catch(error:IllegalStateException) { direct.observedTransaction(args.getString(0)).hex() }
                    } else direct.call(method,args)
                }
                action(WalletConnection(call,{ raw ->
                    direct.transmit(raw)
                    val id=org.bitcoinj.core.Transaction(org.bitcoinj.params.MainNetParams.get(),raw).txId.toString()
                    require(observedAfterBroadcast(direct,id,raw)) { "Broadcast outcome unknown" }
                    id
                }))
            }
        } finally { monitor.unlock() }
    }
    fun <T> use(context: Context, account: PublicWalletAccount, recovery: Boolean = false,
                progress: (Int)->Unit = {}, scanExtra: Int = 20, action: (WalletConnection)->T): T {
        check(monitor.tryLock()) { "Another wallet network operation is running" }
        try {
            FulcrumSettings(context).read()?.let { endpoint ->
                return FulcrumConnection.connect(endpoint).use { connection ->
                    action(WalletConnection(connection::call,{ raw ->
                        connection.call("blockchain.transaction.broadcast",JSONArray().put(raw.hex())) as String
                    }))
                }
            }
            val indices=AddressIndexStore(context,account.walletId).read()
            if(!recovery) require(!indices.discoveryRequired) { "Complete recovery scanning first" }
            require(scanExtra in 20..1000)
            // Normal use watches issued addresses rounded up to the next block of 20. Issuing a new change or
            // receiving address then keeps the same watched set, so the public chain cache is reused instead of rebuilt.
            // Watching a few not-yet-issued addresses of this same wallet is harmless.
            fun window(issued: Int)=(issued/WATCH_BLOCK+1)*WATCH_BLOCK
            val receive=if(recovery) maxOf(1,indices.receive)+scanExtra else window(maxOf(1,indices.receive))
            val change=if(recovery) indices.change+scanExtra else window(indices.change)
            require(receive+change <= 1000) { "The direct scan supports 1,000 addresses per batch; use a compatible indexer for a larger issued range" }
            val owners=(0 until receive).map { account.address(0,it) }+(0 until change).map { account.address(1,it) }
            val directory=File(context.noBackupFilesDir,"direct-${account.walletId}")
            return DirectNodeSession.connect(owners,directory,progress).use { direct ->
                val call: (String,JSONArray)->Any = { method,arguments ->
                    if(method=="blockchain.transaction.get") {
                        try { direct.call(method,arguments) }
                        catch(error: IllegalStateException) { direct.observedTransaction(arguments.getString(0)).hex() }
                    } else direct.call(method,arguments)
                }
                action(WalletConnection(call,{ raw ->
                    direct.transmit(raw)
                    // Positive observation, not socket-write completion, allows an ACCEPTED journal status.
                    val id=org.bitcoinj.core.Transaction(org.bitcoinj.params.MainNetParams.get(),raw).txId.toString()
                    require(observedAfterBroadcast(direct,id,raw)) { "Broadcast outcome unknown" }
                    id
                }))
            }
        } finally { monitor.unlock() }
    }
    fun recover(context: Context,account: PublicWalletAccount,progress: (Int)->Unit = {}): AccountDiscovery {
        var extra=20
        while(true) {
            try {
                return use(context,account,true,progress,extra) { connection ->
                    FulcrumDiscovery(connection::call).scan(AddressIndexStore(context,account.walletId).read(),account::address)
                }
            } catch(error: UnscannedAddressException) {
                // Keep counters unchanged until both branches have a complete gap scan.
                extra=Math.multiplyExact(extra,2)
                require(extra <= 480) { "Recovery exceeds this direct scan batch; use a compatible indexer for a larger address range" }
            }
        }
    }
}

/**
 * True only on positive evidence that the network holds this exact transaction: the node returns identical bytes,
 * or the public explorer (genesis-checked) lists the same transaction ID. Otherwise the outcome stays unknown.
 */
internal fun observedAfterBroadcast(direct: DirectNodeSession, id: String, raw: ByteArray): Boolean {
    runCatching { if(direct.observedTransaction(id).contentEquals(raw)) return true }
    repeat(8) { attempt ->
        val seen=runCatching {
            if(attempt==0) require(ExplorerRepository.fetchJson("/api/block/0").getString("hash")==ExplorerRepository.GENESIS)
            ExplorerRepository.fetchJson("/api/tx/$id").getString("txid")==id
        }.getOrDefault(false)
        if(seen) return true
        Thread.sleep(4000)
    }
    return false
}

internal class WalletConnection(private val read: (String,JSONArray)->Any,
                                private val broadcast: (ByteArray)->String) {
    fun call(method: String,arguments: JSONArray): Any {
        if(method != "blockchain.transaction.broadcast") return read(method,arguments)
        val hex=arguments.getString(0)
        require(hex.length in 20..200_000 && hex.length%2==0 && hex.matches(Regex("[0-9a-f]+")))
        return broadcast(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }
}

