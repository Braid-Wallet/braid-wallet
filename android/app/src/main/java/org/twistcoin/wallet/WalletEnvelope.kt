package org.twistcoin.wallet

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Versioned authenticated encryption; no secrets in JSON, logs or toString. */
internal object WalletEnvelope {
    private val walletAad = ("TwistWallet-vault-2:" + ExplorerRepository.GENESIS).toByteArray(Charsets.UTF_8)
    fun encryptWallet(entropy: ByteArray, descriptor: RecoveryDescriptor, key: SecretKey): ByteArray {
        require(entropy.size == 32)
        val metadata = descriptor.encode().toByteArray(Charsets.UTF_8)
        require(metadata.size <= 2048)
        val plaintext = java.nio.ByteBuffer.allocate(4 + metadata.size + 32)
            .putInt(metadata.size).put(metadata).put(entropy).array()
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,key)
            cipher.updateAAD(walletAad)
            require(cipher.iv.size == 12)
            return byteArrayOf(2) + cipher.iv + cipher.doFinal(plaintext)
        } finally { plaintext.fill(0) }
    }
    fun decryptWallet(record: ByteArray, key: SecretKey): UnlockedWallet {
        require(record.size in 65..4096 && record[0] == 2.toByte()) { "Unsupported wallet record." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,record.copyOfRange(1,13)))
        cipher.updateAAD(walletAad)
        val plaintext = cipher.doFinal(record.copyOfRange(13,record.size))
        try {
            val buffer = java.nio.ByteBuffer.wrap(plaintext)
            val length = buffer.int
            require(length in 1..2048 && buffer.remaining() == length + 32)
            val metadata = ByteArray(length).also { buffer.get(it) }
            val descriptor = RecoveryDescriptor.decode(String(metadata,Charsets.UTF_8))
            return UnlockedWallet(ByteArray(32).also { buffer.get(it) },descriptor)
        } finally { plaintext.fill(0) }
    }
    private val aad = ("TwistWallet-vault-1:" + ExplorerRepository.GENESIS).toByteArray(Charsets.UTF_8)
    fun encrypt(entropy: ByteArray, key: SecretKey): ByteArray {
        require(entropy.size == 32)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        require(cipher.iv.size == 12)
        return byteArrayOf(1) + cipher.iv + cipher.doFinal(entropy)
    }
    fun decrypt(record: ByteArray, key: SecretKey): ByteArray {
        require(record.size == 61 && record[0] == 1.toByte()) { "Unrecognised wallet vault." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, record.copyOfRange(1,13)))
        cipher.updateAAD(aad)
        return cipher.doFinal(record.copyOfRange(13,61)).also { require(it.size == 32) }
    }
}

internal class UnlockedWallet(val entropy: ByteArray, val descriptor: RecoveryDescriptor) : AutoCloseable {
    override fun close() { entropy.fill(0) }
}
