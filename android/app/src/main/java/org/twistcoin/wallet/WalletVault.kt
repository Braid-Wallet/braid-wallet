package org.twistcoin.wallet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Device-bound vault. Recovery words must be backed up separately by the owner. */
class WalletVault internal constructor(context: Context, private val testKeyProvider: ((Boolean) -> SecretKey)? = null) {
    companion object { private val monitor=Any() }
    private val storage = AtomicFile(File(context.noBackupFilesDir, "wallet-v1.vault"))
    private val alias = "twist-wallet-vault-v1"
    fun exists(): Boolean = synchronized(monitor) { storage.baseFile.exists() || File(storage.baseFile.path + ".bak").exists() }
    private fun key(create: Boolean): SecretKey {
        testKeyProvider?.let { return it(create) }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        check(create) { "Wallet unlock key is unavailable. Restore using recovery words." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            val spec = KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(false)
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                spec.setUserAuthenticationParameters(30, KeyProperties.AUTH_DEVICE_CREDENTIAL or KeyProperties.AUTH_BIOMETRIC_STRONG)
            } else {
                @Suppress("DEPRECATION")
                spec.setUserAuthenticationValidityDurationSeconds(30)
            }
            init(spec.build())
        }.generateKey()
    }
    fun create(entropy: ByteArray) = synchronized(monitor) {
        check(!exists()) { "A wallet already exists. It cannot be replaced by creating another." }
        val encrypted = WalletEnvelope.encrypt(entropy,key(true))
        val stream = storage.startWrite()
        try { stream.write(encrypted); storage.finishWrite(stream) }
        catch (error: Exception) { storage.failWrite(stream); throw error }
    }
    internal fun createWallet(entropy: ByteArray, descriptor: RecoveryDescriptor) = synchronized(monitor) {
        check(!exists()) { "A wallet already exists. It cannot be replaced by creating another." }
        val encrypted = WalletEnvelope.encryptWallet(entropy,descriptor,key(true))
        val stream = storage.startWrite()
        try { stream.write(encrypted); storage.finishWrite(stream) }
        catch (error: Exception) { storage.failWrite(stream); throw error }
    }
    internal fun unlockWallet(): UnlockedWallet = synchronized(monitor) {
        check(exists()) { "No local wallet exists." }
        val record = storage.openRead().use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(512)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 4096) { "Wallet vault is damaged." }
                output.write(buffer,0,count)
            }
            output.toByteArray()
        }
        WalletEnvelope.decryptWallet(record,key(false))
    }
    fun unlock(): ByteArray = synchronized(monitor) {
        check(exists()) { "No local wallet exists." }
        val record = storage.openRead().use { stream ->
            val buffer = ByteArray(62)
            var size = 0
            while (size < buffer.size) {
                val count = stream.read(buffer,size,buffer.size-size)
                if (count < 0) break
                size += count
            }
            require(size == 61) { "Wallet vault is damaged." }
            buffer.copyOf(size)
        }
        // Never recreate a lost/inaccessible key while attempting recovery.
        WalletEnvelope.decrypt(record,key(false))
    }
}



