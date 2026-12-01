package org.twistcoin.wallet

import org.bitcoinj.core.Base58
import org.bitcoinj.core.ECKey
import org.bitcoinj.core.Utils
import java.math.BigInteger

internal enum class ImportedAddressKind { NATIVE, LEGACY }

/** Twist mainnet WIF only. Neither this class nor its errors expose key material. */
internal class ImportedPrivateKey private constructor(private val secret: ByteArray, val compressed: Boolean) : AutoCloseable {
    private var closed=false
    companion object {
        const val WIF_VERSION=193
        fun parse(wif: String): ImportedPrivateKey {
            val text=wif.trim()
            require(text.length in 50..53) { "Enter a complete TwistCoin mainnet private key in WIF format." }
            val decoded=try { Base58.decodeChecked(text) } catch(error:Exception) { throw IllegalArgumentException("Invalid private key or checksum.") }
            try {
                if((decoded[0].toInt() and 255)==SweepKey.WIF_VERSION) throw IllegalArgumentException("This is a Bitcoin or Bitcoin Cash key. Use Sweep on the Bitcoin page or in Settings instead.")
                require((decoded[0].toInt() and 255)==WIF_VERSION && decoded.size in 33..34) { "This is not a TwistCoin mainnet WIF private key." }
                require(decoded.size==33 || decoded[33]==1.toByte()) { "Invalid private-key compression marker." }
                return fromBytes(decoded.copyOfRange(1,33),decoded.size==34)
            } finally { decoded.fill(0) }
        }
        fun fromBytes(bytes: ByteArray, compressed: Boolean): ImportedPrivateKey {
            try {
                require(bytes.size==32)
                val scalar=BigInteger(1,bytes)
                require(scalar > BigInteger.ONE && scalar < ECKey.CURVE.n) { "Unsupported or invalid private key." }
                return ImportedPrivateKey(bytes.copyOf(),compressed)
            } finally { bytes.fill(0) }
        }
    }
    @Synchronized fun <T> withKey(action: (ECKey)->T): T {
        check(!closed)
        return action(ECKey.fromPrivate(secret,compressed))
    }
    fun address(kind: ImportedAddressKind): TwistAddress = withKey { key ->
        when(kind) {
            ImportedAddressKind.NATIVE -> { require(compressed) { "Native SegWit requires a compressed private key." }; WalletDerivation.addressFromPublicKey(key.pubKey) }
            ImportedAddressKind.LEGACY -> TwistAddress.parse(Base58.encodeChecked(65,Utils.sha256hash160(key.pubKey)))
        }
    }
    @Synchronized fun exportWif(): String {
        check(!closed)
        val payload=if(compressed) secret+byteArrayOf(1) else secret.copyOf()
        try { return Base58.encodeChecked(WIF_VERSION,payload) } finally { payload.fill(0) }
    }
    @Synchronized fun secretCopy(): ByteArray { check(!closed); return secret.copyOf() }
    @Synchronized override fun close() { secret.fill(0); closed=true }
}
