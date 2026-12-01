package org.twistcoin.wallet

import org.bitcoinj.core.Base58
import org.bitcoinj.core.Bech32
import java.security.MessageDigest
import java.util.Locale

data class TwistAddress(val text: String, val script: ByteArray, val type: String) {
    val scriptHex: String get() = script.joinToString("") { "%02x".format(it.toInt() and 255) }
    val electrumHash: String get() = MessageDigest.getInstance("SHA-256").digest(script).reversedArray().joinToString("") { "%02x".format(it.toInt() and 255) }
    companion object {
        /** A made-up address nobody holds the key to: the first-run placeholder and the address used in tests. */
        const val EXAMPLE_ADDRESS = "tw1qv8hyjs5h45rp2d0pr3ce7angamm2cc5xwtdl78"
        fun parse(input: String): TwistAddress {
            val text = input.trim()
            require(text.length in 26..90) { "Enter a TwistCoin public address." }
            if (text.lowercase(Locale.ROOT).startsWith("tw1")) {
                val decoded = Bech32.decode(text)
                require(decoded.hrp == "tw" && decoded.data.isNotEmpty()) { "This is not a TwistCoin mainnet address." }
                val version = decoded.data[0].toInt()
                require(version in 0..1) { "This witness address type is not supported." }
                require(decoded.encoding == if (version == 0) Bech32.Encoding.BECH32 else Bech32.Encoding.BECH32M) { "Incorrect witness checksum type." }
                // Convert library-decoded 5-bit symbols to bytes; no hash/signature primitive is implemented here.
                var accumulator = 0
                var bits = 0
                val program = ArrayList<Byte>()
                decoded.data.drop(1).forEach {
                    accumulator = ((accumulator shl 5) or it.toInt()) and 0xffff
                    bits += 5
                    if (bits >= 8) { bits -= 8; program.add((accumulator shr bits).toByte()) }
                }
                require(bits < 5 && ((accumulator shl (8 - bits)) and 255) == 0) { "Invalid witness padding." }
                require(if (version == 0) program.size == 20 || program.size == 32 else program.size == 32) { "Invalid witness program length." }
                val type = if (version == 1) "Taproot" else if (program.size == 20) "Native SegWit" else "SegWit script"
                return TwistAddress(text.lowercase(Locale.ROOT), byteArrayOf(if (version == 0) 0 else 0x51, program.size.toByte()) + program.toByteArray(), type)
            }
            val payload = Base58.decodeChecked(text)
            require(payload.size == 21) { "Invalid address length." }
            val hash = payload.copyOfRange(1,21)
            return when (payload[0].toInt() and 255) {
                65 -> TwistAddress(text, byteArrayOf(0x76, 0xa9.toByte(), 0x14) + hash + byteArrayOf(0x88.toByte(),0xac.toByte()), "Legacy")
                63 -> TwistAddress(text, byteArrayOf(0xa9.toByte(),0x14) + hash + byteArrayOf(0x87.toByte()), "Script")
                else -> throw IllegalArgumentException("This is not a TwistCoin mainnet address.")
            }
        }
    }
}
