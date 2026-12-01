package org.twistcoin.wallet

import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.HDKeyDerivation
import org.bitcoinj.crypto.MnemonicCode
import org.bitcoinj.core.Bech32

/** Explicit account path: no assumed TwistCoin SLIP44 allocation or extended-key export. */
internal object WalletDerivation {
    fun publicKey(words: List<String>, coinType: Int, change: Int, index: Int): ByteArray {
        return withSigningKey(words,coinType,change,index) { it.pubKey.copyOf() }
    }
    /** Keep derived private keys scoped to the operation; JVM immutable integers cannot be reliably wiped. */
    fun <T> withSigningKey(words: List<String>, coinType: Int, change: Int, index: Int, operation: (org.bitcoinj.core.ECKey) -> T): T {
        require(coinType >= 0 && change in 0..1 && index >= 0)
        MnemonicCode.INSTANCE.check(words)
        val seed = MnemonicCode.toSeed(words, "")
        try {
            var key = HDKeyDerivation.createMasterPrivateKey(seed)
            listOf(ChildNumber(84,true),ChildNumber(coinType,true),ChildNumber(0,true),
                ChildNumber(change,false),ChildNumber(index,false)).forEach {
                key = HDKeyDerivation.deriveChildKey(key,it)
            }
            return operation(key)
        } finally { seed.fill(0) }
    }
    /**
     * Signing keys for many coins at once: the recovery seed is computed once (it is deliberately slow) and each key is
     * derived from it in a plain loop, so hundreds of coins neither take minutes nor nest deeply. Keys stay scoped.
     */
    fun <T> withSigningKeys(words: List<String>, coinType: Int, locations: List<KeyLocation>, operation: (List<org.bitcoinj.core.ECKey>) -> T): T {
        require(coinType >= 0 && locations.isNotEmpty())
        MnemonicCode.INSTANCE.check(words)
        val seed = MnemonicCode.toSeed(words, "")
        try {
            var account = HDKeyDerivation.createMasterPrivateKey(seed)
            listOf(ChildNumber(84,true),ChildNumber(coinType,true),ChildNumber(0,true)).forEach { account = HDKeyDerivation.deriveChildKey(account,it) }
            val branches = HashMap<Int,org.bitcoinj.crypto.DeterministicKey>()
            val keys = locations.map { location ->
                val branch = branches.getOrPut(location.branch) { HDKeyDerivation.deriveChildKey(account,ChildNumber(location.branch,false)) }
                HDKeyDerivation.deriveChildKey(branch,ChildNumber(location.index,false))
            }
            return operation(keys)
        } finally { seed.fill(0) }
    }
    fun address(words: List<String>, coinType: Int, change: Int, index: Int): TwistAddress {
        val pubkey = publicKey(words,coinType,change,index)
        return addressFromPublicKey(pubkey)
    }
    fun publicAccount(words: List<String>, coinType: Int): PublicWalletAccount {
        require(coinType >= 0); MnemonicCode.INSTANCE.check(words)
        val seed=MnemonicCode.toSeed(words,"")
        try {
            var key=HDKeyDerivation.createMasterPrivateKey(seed)
            listOf(ChildNumber(84,true),ChildNumber(coinType,true),ChildNumber(0,true)).forEach { key=HDKeyDerivation.deriveChildKey(key,it) }
            return PublicWalletAccount(key.dropPrivateBytes().dropParent())
        } finally { seed.fill(0) }
    }
    fun addressFromPublicKey(pubkey: ByteArray): TwistAddress {
        require(pubkey.size == 33 && pubkey[0].toInt() in 2..3)
        val hash = org.bitcoinj.core.Utils.sha256hash160(pubkey)
        // Encode witness version 0 and public-key hash with the established Bech32 codec.
        val symbols = ArrayList<Byte>().apply { add(0) }
        var accumulator = 0
        var bits = 0
        hash.forEach {
            accumulator = ((accumulator shl 8) or (it.toInt() and 255)) and 0xffff
            bits += 8
            while (bits >= 5) { bits -= 5; symbols.add(((accumulator shr bits) and 31).toByte()) }
        }
        if (bits > 0) symbols.add(((accumulator shl (5-bits)) and 31).toByte())
        return TwistAddress.parse(Bech32.encode(Bech32.Encoding.BECH32,"tw",symbols.toByteArray()))
    }
}

internal class PublicWalletAccount(private val account: org.bitcoinj.crypto.DeterministicKey) {
    init { require(account.isPubKeyOnly && account.parent == null) }
    fun encode(): String = account.serializePubB58(org.bitcoinj.params.MainNetParams.get())
    companion object {
        fun decode(value: String): PublicWalletAccount {
            require(value.length in 100..120 && value.startsWith("xpub"))
            return PublicWalletAccount(org.bitcoinj.crypto.DeterministicKey.deserializeB58(value,org.bitcoinj.params.MainNetParams.get()).dropParent())
        }
    }
    fun address(branch: Int,index: Int): TwistAddress {
        KeyLocation(branch,index)
        val change=HDKeyDerivation.deriveChildKey(account,ChildNumber(branch,false))
        return WalletDerivation.addressFromPublicKey(HDKeyDerivation.deriveChildKey(change,ChildNumber(index,false)).pubKey)
    }
    val walletId: String get() = address(0,0).electrumHash
}
