package org.twistcoin.wallet

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class ImportedKeyEntry(val address: String, val kind: ImportedAddressKind)

internal object ImportedKeyEnvelope {
    private fun aad(header: ByteArray)=("TwistWallet-import-1:"+ExplorerRepository.GENESIS).toByteArray()+header
    fun metadata(record: ByteArray): Pair<ImportedKeyEntry,Int> {
        require(record.size in 65..256 && record[0]==1.toByte()) { "Imported wallet record is damaged." }
        val kind=when(record[1].toInt()) { 0->ImportedAddressKind.NATIVE; 1->ImportedAddressKind.LEGACY; else->error("Invalid imported address format") }
        val length=record[2].toInt() and 255
        require(length in 26..90 && record.size==3+length+12+49)
        val address=TwistAddress.parse(String(record,3,length,Charsets.US_ASCII)).text
        val parsed=TwistAddress.parse(address)
        require((kind==ImportedAddressKind.NATIVE && parsed.script.size==22) || (kind==ImportedAddressKind.LEGACY && parsed.script.size==25))
        return ImportedKeyEntry(address,kind) to (3+length)
    }
    fun encrypt(privateKey: ImportedPrivateKey,kind: ImportedAddressKind,key: SecretKey): ByteArray {
        val address=privateKey.address(kind).text.toByteArray(Charsets.US_ASCII)
        val header=byteArrayOf(1,if(kind==ImportedAddressKind.NATIVE) 0 else 1,address.size.toByte())+address
        val secret=privateKey.secretCopy()
        val plaintext=byteArrayOf(if(privateKey.compressed) 1 else 0)+secret
        secret.fill(0)
        try {
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,key); cipher.updateAAD(aad(header))
            require(cipher.iv.size==12)
            return header+cipher.iv+cipher.doFinal(plaintext)
        } finally { plaintext.fill(0) }
    }
    fun decrypt(record: ByteArray,key: SecretKey): ImportedPrivateKey {
        val (entry,start)=metadata(record)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,record.copyOfRange(start,start+12)))
        cipher.updateAAD(aad(record.copyOfRange(0,start)))
        val plaintext=cipher.doFinal(record.copyOfRange(start+12,record.size))
        try {
            require(plaintext.size==33 && plaintext[0].toInt() in 0..1)
            val imported=ImportedPrivateKey.fromBytes(plaintext.copyOfRange(1,33),plaintext[0]==1.toByte())
            try { require(imported.address(entry.kind).text==entry.address); return imported }
            catch(error:Exception) { imported.close(); throw error }
        } finally { plaintext.fill(0) }
    }
}
