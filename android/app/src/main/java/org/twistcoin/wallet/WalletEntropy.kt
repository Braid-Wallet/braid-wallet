package org.twistcoin.wallet

import java.security.SecureRandom
import org.bitcoinj.crypto.MnemonicCode

/** Secrets stay in the caller's memory; never log or persist the returned words unencrypted. */
object WalletEntropy {
    fun generate(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }
    fun recoveryWords(entropy: ByteArray): List<String> {
        require(entropy.size == 32) { "A new wallet requires 256 bits of entropy." }
        return MnemonicCode.INSTANCE.toMnemonic(entropy)
    }
    fun restoreText(text: String): ByteArray {
        require(text.length <= 4096) { "Recovery input is too long." }
        val words = text.trim().lowercase(java.util.Locale.ROOT).split(Regex("\\s+"))
        return restoreEntropy(words)
    }
    fun restoreEntropy(words: List<String>): ByteArray {
        require(words.size == 24) { "Enter the 24 recovery words." }
        return MnemonicCode.INSTANCE.toEntropy(words)
    }
}

