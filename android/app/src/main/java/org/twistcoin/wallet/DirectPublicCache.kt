package org.twistcoin.wallet

import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.script.Script
import org.bitcoinj.store.SPVBlockStore
import org.bitcoinj.wallet.Protos
import org.bitcoinj.wallet.Wallet
import org.bitcoinj.wallet.WalletProtobufSerializer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/** Disposable public chain cache. Damaged/mismatched state is rebuilt; the Send journal is never touched. */
internal class DirectPublicCache(private val directory: File, private val params: NetworkParameters,
                                 private val scripts: List<ByteArray>) {
    private val ledger=File(directory,"public-wallet.pb")
    private val chainFile=File(directory,"headers.spv")
    private val temporary=File(directory,"public-wallet.tmp")
    init {
        require(scripts.size in 1..1000)
        require(directory.isDirectory || directory.mkdirs())
    }
    fun open(): Pair<SPVBlockStore,Wallet> {
        var store: SPVBlockStore?=null
        try {
            require(!temporary.exists() && ledger.isFile && ledger.length() in 1..16_000_000)
            val proto=ledger.inputStream().use { Protos.Wallet.parseFrom(it) }
            // Reject keys before deserialization; no seed/key data belongs in this cache.
            require(proto.keyCount == 0 && proto.networkIdentifier == params.id && proto.extensionCount == 0)
            val wallet=WalletProtobufSerializer().readWallet(params, emptyArray(),proto)
            require(wallet.keyChainGroupSize == 0 && matchesScripts(wallet))
            store=SPVBlockStore(params,chainFile,100_000,false)
            require(store.chainHead.header.hash == wallet.lastBlockSeenHash && store.chainHead.height == wallet.lastBlockSeenHeight)
            return store to wallet
        } catch(error: Exception) {
            // Reset through the library instead of deleting a memory-mapped file (Windows keeps mappings alive).
            // A held store lock or invalid header store fails closed; never remove another session's file.
            val reset=store ?: SPVBlockStore(params,chainFile,100_000,false)
            try {
                reset.clear()
                for(file in listOf(ledger,temporary)) require(!file.exists() || file.delete()) { "Cannot rebuild public synchronization cache" }
            } catch(failure: Exception) { reset.close(); throw failure }
            val wallet=Wallet.createBasic(params)
            wallet.addWatchedScripts(scripts.map { Script(it,params.genesisBlock.timeSeconds) })
            return reset to wallet
        }
    }
    fun save(wallet: Wallet) {
        val bytes=encode(wallet)
        FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
        // Java NIO atomic replacement is available on Android26+ and Windows; both files are in one directory.
        java.nio.file.Files.move(temporary.toPath(),ledger.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }
    fun clone(wallet: Wallet): Wallet {
        val proto=Protos.Wallet.parseFrom(encode(wallet))
        return WalletProtobufSerializer().readWallet(params,emptyArray(),proto)
    }
    private fun encode(wallet: Wallet): ByteArray {
        require(wallet.keyChainGroupSize == 0 && matchesScripts(wallet))
        val output=ByteArrayOutputStream()
        WalletProtobufSerializer().writeWallet(wallet,output)
        val bytes=output.toByteArray()
        require(bytes.size <= 16_000_000) { "Public wallet history exceeds synchronization limit" }
        return bytes
    }
    private fun matchesScripts(wallet: Wallet): Boolean =
        wallet.watchedScripts.map { Sha256Hash.of(it.program) }.toSet() == scripts.map { Sha256Hash.of(it) }.toSet()
}
