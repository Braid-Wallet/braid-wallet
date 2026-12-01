package org.twistcoin.wallet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.bitcoinj.core.Base58
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],shadows=[AtomicFileRenameShadow::class])
class ImportedKeyTest {
    private val secret=ByteArray(32).apply { this[31]=2 }
    private val encryptionKey=KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var context:Context
    @Before fun clean() {
        context=ApplicationProvider.getApplicationContext()
        val directory=File(context.noBackupFilesDir,"imported-wallets")
        check(directory.canonicalFile.parentFile==context.noBackupFilesDir.canonicalFile)
        directory.deleteRecursively()
    }
    @Test fun compressedAndUncompressedTwistWifRoundTripWithoutSecretToString() {
        for(compressed in listOf(true,false)) ImportedPrivateKey.fromBytes(secret.copyOf(),compressed).use { key ->
            val wif=key.exportWif()
            ImportedPrivateKey.parse("  $wif  ").use { restored ->
                assertEquals(compressed,restored.compressed)
                assertEquals(key.address(ImportedAddressKind.LEGACY).text,restored.address(ImportedAddressKind.LEGACY).text)
                if(compressed) assertEquals(key.address(ImportedAddressKind.NATIVE).text,restored.address(ImportedAddressKind.NATIVE).text)
                else assertThrows(IllegalArgumentException::class.java) { restored.address(ImportedAddressKind.NATIVE) }
            }
            assertFalse(key.toString().contains(wif))
        }
    }
    @Test fun independentlyGeneratedPythonVectorsMatchWifAndPublicScripts() {
        val vectors=org.json.JSONObject(javaClass.getResourceAsStream("/import-key-vectors.json")!!.bufferedReader().use { it.readText() }).getJSONArray("vectors")
        for(index in 0 until vectors.length()) {
            val vector=vectors.getJSONObject(index)
            ImportedPrivateKey.parse(vector.getString("wif")).use { key ->
                assertEquals(vector.getBoolean("compressed"),key.compressed)
                assertEquals(vector.getString("wif"),key.exportWif())
                assertEquals(vector.getString("legacyAddress"),key.address(ImportedAddressKind.LEGACY).text)
                key.withKey { assertEquals(vector.getString("publicKey"),it.pubKey.joinToString("") { b -> "%02x".format(b.toInt() and 255) }) }
                if(key.compressed) assertEquals("0014"+vector.getString("publicKeyHash"),key.address(ImportedAddressKind.NATIVE).scriptHex)
            }
        }
    }
    @Test fun foreignNetworksInvalidMarkersChecksumsAndScalarsRejected() {
        for(version in listOf(128,239,255,65)) assertThrows(IllegalArgumentException::class.java) {
            ImportedPrivateKey.parse(Base58.encodeChecked(version,secret+byteArrayOf(1)))
        }
        assertThrows(IllegalArgumentException::class.java) { ImportedPrivateKey.parse(Base58.encodeChecked(193,secret+byteArrayOf(2))) }
        assertThrows(IllegalArgumentException::class.java) { ImportedPrivateKey.parse(Base58.encodeChecked(193,ByteArray(32))) }
        ImportedPrivateKey.fromBytes(secret.copyOf(),true).use { key ->
            val text=key.exportWif()
            assertThrows(IllegalArgumentException::class.java) { ImportedPrivateKey.parse(text.dropLast(1)+if(text.last()=='1') "2" else "1") }
        }
    }
    @Test fun encryptedNativeAndLegacyRecordsAuthenticateAllMetadataAndCiphertext() {
        for(kind in ImportedAddressKind.entries) ImportedPrivateKey.fromBytes(secret.copyOf(),true).use { original ->
            val record=ImportedKeyEnvelope.encrypt(original,kind,encryptionKey)
            val entry=ImportedKeyEnvelope.metadata(record).first
            assertEquals(original.address(kind).text,entry.address)
            assertFalse(String(record,Charsets.ISO_8859_1).contains(original.exportWif()))
            ImportedKeyEnvelope.decrypt(record,encryptionKey).use { assertEquals(original.exportWif(),it.exportWif()) }
            for(index in listOf(0,1,3,record.lastIndex)) {
                val damaged=record.copyOf().apply { this[index]=(this[index].toInt() xor 1).toByte() }
                assertThrows(Exception::class.java) { ImportedKeyEnvelope.decrypt(damaged,encryptionKey) }
            }
            assertThrows(Exception::class.java) { ImportedKeyEnvelope.decrypt(record,encryptionKey.let { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }) }
        }
    }
    @Test fun importedWalletPersistsWithoutReplacingSeedVaultAndRejectsOverwrite() {
        val seedFile=File(context.noBackupFilesDir,"wallet-v1.vault")
        val existing=byteArrayOf(1,2,3,4)
        seedFile.writeBytes(existing)
        ImportedPrivateKey.fromBytes(secret.copyOf(),true).use { key ->
            val vault=ImportedKeyVault(context) { encryptionKey }
            val entry=vault.import(key,ImportedAddressKind.NATIVE)
            assertEquals(listOf(entry),ImportedKeyVault(context) { encryptionKey }.entries())
            ImportedKeyVault(context) { encryptionKey }.unlock(entry.address).use { assertEquals(key.exportWif(),it.exportWif()) }
            assertThrows(IllegalArgumentException::class.java) { vault.import(key,ImportedAddressKind.NATIVE) }
            assertArrayEquals(existing,seedFile.readBytes())
            assertEquals(1,vault.entries().size)
        }
    }
    @Test fun closedPrivateKeyCannotBeReusedAndIncompleteRecordFailsClosed() {
        val key=ImportedPrivateKey.fromBytes(secret.copyOf(),true)
        val address=key.address(ImportedAddressKind.NATIVE)
        key.close()
        assertThrows(IllegalStateException::class.java) { key.exportWif() }
        val directory=File(context.noBackupFilesDir,"imported-wallets").apply { mkdirs() }
        File(directory,address.electrumHash+".vault.new").writeBytes(byteArrayOf(1))
        assertThrows(IllegalArgumentException::class.java) { ImportedKeyVault(context) { encryptionKey }.entries() }
    }
    @Test fun addingAnotherImportNeverRecreatesLostEncryptionKey() {
        ImportedPrivateKey.fromBytes(secret.copyOf(),true).use { key ->
            ImportedKeyVault(context) { encryptionKey }.import(key,ImportedAddressKind.NATIVE)
            val unavailable=ImportedKeyVault(context) { create ->
                assertFalse("Must not create replacement encryption key",create)
                throw IllegalStateException("Key unavailable")
            }
            assertThrows(IllegalStateException::class.java) { unavailable.import(key,ImportedAddressKind.LEGACY) }
            assertEquals(1,ImportedKeyVault(context) { encryptionKey }.entries().size)
        }
    }
}
