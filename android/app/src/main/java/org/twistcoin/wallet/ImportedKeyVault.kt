package org.twistcoin.wallet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Separate imported wallets never rewrite the funded HD vault or its address counters. */
internal class ImportedKeyVault(context: Context,private val testKeyProvider: ((Boolean)->SecretKey)?=null) {
    companion object { private val monitor=Any(); const val LIMIT=20 }
    private val directory=File(context.noBackupFilesDir,"imported-wallets")
    private fun file(address: String)=AtomicFile(File(directory,TwistAddress.parse(address).electrumHash+".vault"))
    private fun key(create: Boolean): SecretKey {
        testKeyProvider?.let { return it(create) }
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias="twist-imported-wallets-v1"
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        check(create) { "Imported-wallet unlock key is unavailable. Keep the original private key and preserve app data." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            val spec=KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(false)
            if(android.os.Build.VERSION.SDK_INT>=30) spec.setUserAuthenticationParameters(30,KeyProperties.AUTH_DEVICE_CREDENTIAL or KeyProperties.AUTH_BIOMETRIC_STRONG)
            else { @Suppress("DEPRECATION") spec.setUserAuthenticationValidityDurationSeconds(30) }
            init(spec.build())
        }.generateKey()
    }
    private fun read(storage: AtomicFile): ByteArray=storage.openRead().use { stream ->
        val bytes=stream.readBytesBounded(256)
        ImportedKeyEnvelope.metadata(bytes)
        bytes
    }
    fun entries(): List<ImportedKeyEntry> = synchronized(monitor) {
        if(!directory.exists()) return@synchronized emptyList()
        require(directory.isDirectory)
        val files=directory.listFiles() ?: error("Cannot read imported wallets")
        require(files.size<=LIMIT*3)
        val names=files.map { entry ->
            require(entry.isFile && entry.name.matches(Regex("[0-9a-f]{64}\\.vault(\\.bak|\\.new)?")))
            entry.name.removeSuffix(".bak").removeSuffix(".new")
        }.distinct().sorted()
        require(names.size<=LIMIT)
        names.map { name ->
            val storage=AtomicFile(File(directory,name))
            require(storage.baseFile.exists() || File(storage.baseFile.path+".bak").exists()) { "Incomplete imported wallet record" }
            val entry=ImportedKeyEnvelope.metadata(read(storage)).first
            require(file(entry.address).baseFile.name==name)
            entry
        }
    }
    fun import(privateKey: ImportedPrivateKey,kind: ImportedAddressKind): ImportedKeyEntry = synchronized(monitor) {
        val address=privateKey.address(kind).text
        val current=entries()
        require(current.none { it.address==address }) { "This address is already imported. Its stored key was kept." }
        require(current.size<LIMIT) { "You can import up to $LIMIT wallets." }
        check(directory.isDirectory || directory.mkdirs())
        // Never replace a missing encryption key while other imported wallets still exist.
        val encrypted=ImportedKeyEnvelope.encrypt(privateKey,kind,key(current.isEmpty()))
        val storage=file(address); val stream=storage.startWrite()
        try { stream.write(encrypted); storage.finishWrite(stream) }
        catch(error:Exception) { storage.failWrite(stream); throw error }
        check(read(storage).contentEquals(encrypted)) { "Imported wallet could not be verified after saving" }
        ImportedKeyEntry(address,kind)
    }
    fun unlock(address: String): ImportedPrivateKey = synchronized(monitor) {
        val record=read(file(address))
        require(ImportedKeyEnvelope.metadata(record).first.address==TwistAddress.parse(address).text)
        ImportedKeyEnvelope.decrypt(record,key(false))
    }
}

private fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
    val result=java.io.ByteArrayOutputStream(); val buffer=ByteArray(256)
    while(true) { val count=read(buffer); if(count<0) break; require(result.size()+count<=limit); result.write(buffer,0,count) }
    return result.toByteArray()
}
