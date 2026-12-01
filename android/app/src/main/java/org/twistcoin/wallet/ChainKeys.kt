package org.twistcoin.wallet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.bitcoinj.core.Utils
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A Bitcoin / Bitcoin Cash private key kept in this app (an "imported key"), so its coins can be spent directly.
 * Public part only: the key's hash identifies its addresses on both chains; the secret stays encrypted in the vault.
 */
internal data class ChainKeyEntry(val id: String, val compressed: Boolean, val name: String) {
    val hash: ByteArray get() = ChainNetwork.hexBytes(id)
    fun sources(chain: Chain): List<SweepSource> = keySources(chain,hash,compressed)
    /**
     * Where change goes: the key's printed old-style address (1… / bitcoincash:q…), the one on the paper wallet, so the
     * paper wallet stays a complete backup in any other wallet that only checks that address.
     */
    fun changeSource(chain: Chain): SweepSource = sources(chain).first { it.script==SweepScript.P2PKH }
    /** The address shown for receiving more coins to this key. */
    fun receiveAddress(chain: Chain): String = changeSource(chain).address.text
}

/**
 * Encrypted store for imported Bitcoin / Bitcoin Cash keys. Same protection as TwistCoin imported keys: AES-GCM with a
 * key held in Android Keystore that only works for 30 seconds after the phone unlock. Kept out of backups.
 * The recovery words do NOT restore these keys; the original paper wallet stays their backup.
 */
internal class ChainKeyVault(private val context: Context, private val testKeyProvider: ((Boolean)->SecretKey)? = null) {
    companion object {
        private val monitor=Any()
        const val LIMIT=20
        private const val ALIAS="braid-chain-keys-v1"
        private const val RECORD=1+1+20+12+32+16
        private fun aad(header: ByteArray)="BraidWallet-chainkey-1:".toByteArray()+header
        const val LOCK_CHANGED="Your phone's screen lock was changed, so Android has locked imported keys on this phone for good. The coins are safe on the paper wallet: remove this key and import it again."
    }
    private val directory=File(context.noBackupFilesDir,"chain-keys")
    private val names get()=context.getSharedPreferences("chain-key-names",Context.MODE_PRIVATE)
    private fun file(id: String): AtomicFile { require(id.matches(Regex("[0-9a-f]{40}"))); return AtomicFile(File(directory,"$id.ckey")) }
    private fun key(create: Boolean): SecretKey {
        testKeyProvider?.let { return it(create) }
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS,null) as? SecretKey)?.let { return it }
        check(create) { "The imported-key lock is unavailable. Keep the original private key and preserve app data." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            val spec=KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(false)
            if(android.os.Build.VERSION.SDK_INT>=30) spec.setUserAuthenticationParameters(30,KeyProperties.AUTH_DEVICE_CREDENTIAL or KeyProperties.AUTH_BIOMETRIC_STRONG)
            else { @Suppress("DEPRECATION") spec.setUserAuthenticationValidityDurationSeconds(30) }
            init(spec.build())
        }.generateKey()
    }
    private fun read(id: String): ByteArray = file(id).readFully().also { record ->
        require(record.size==RECORD && record[0]==1.toByte() && record[1].toInt() in 0..1) { "Imported key record is damaged." }
        require(Utils.HEX.encode(record.copyOfRange(2,22))==id) { "Imported key record is damaged." }
    }

    fun entries(): List<ChainKeyEntry> = synchronized(monitor) {
        if(!directory.exists()) return@synchronized emptyList()
        val ids=(directory.listFiles() ?: error("Cannot read imported keys")).mapNotNull { f ->
            Regex("([0-9a-f]{40})\\.ckey(\\.bak|\\.new)?").matchEntire(f.name)?.groupValues?.get(1) }.distinct().sorted()
        require(ids.size<=LIMIT)
        ids.mapNotNull { id -> runCatching { val r=read(id); ChainKeyEntry(id,r[1]==1.toByte(),names.getString(id,null) ?: "Imported key") }.getOrNull() }
    }

    /** Android disables the lock for good when the phone's screen lock is removed or reset. */
    private fun <T> keystore(action: ()->T): T = try { action() } catch(e: android.security.keystore.KeyPermanentlyInvalidatedException) {
        throw IllegalStateException(LOCK_CHANGED) }
    private fun resetLock() { if(testKeyProvider==null) runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } }

    /** Saves the key. Must be called within 30 seconds of a phone unlock. Returns the new entry. */
    fun import(key: SweepKey, name: String): ChainKeyEntry = synchronized(monitor) {
        val label=name.trim().ifEmpty { "Imported key" }
        require(label.length<=40 && label.none { it.isISOControl() }) { "Use a name of up to 40 characters without line breaks." }
        val hash=key.hash160(); val id=Utils.HEX.encode(hash)
        val current=entries()
        require(current.none { it.id==id }) { "This key is already in the app." }
        require(current.size<LIMIT) { "You can keep up to $LIMIT imported keys." }
        check(directory.isDirectory || directory.mkdirs())
        val header=byteArrayOf(1,if(key.compressed) 1 else 0)+hash
        val secret=key.secretCopy()
        // With no keys left, start from a fresh lock (an old one may have been disabled by a screen-lock change).
        if(current.isEmpty()) resetLock()
        val record=try {
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            keystore { cipher.init(Cipher.ENCRYPT_MODE,key(current.isEmpty())) }; cipher.updateAAD(aad(header))
            require(cipher.iv.size==12)
            header+cipher.iv+cipher.doFinal(secret)
        } finally { secret.fill(0) }
        val storage=file(id); val stream=storage.startWrite()
        try { stream.write(record); storage.finishWrite(stream) } catch(error: Exception) { storage.failWrite(stream); throw error }
        check(read(id).contentEquals(record)) { "Imported key could not be verified after saving" }
        names.edit().putString(id,label).apply()
        ChainKeyEntry(id,key.compressed,label)
    }

    /** Decrypts a key for one payment. Must be called within 30 seconds of a phone unlock; close() the result after use. */
    fun unlock(entry: ChainKeyEntry): SweepKey = synchronized(monitor) {
        val record=read(entry.id)
        val header=record.copyOfRange(0,22)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        keystore { cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,record.copyOfRange(22,34))) }
        cipher.updateAAD(aad(header))
        val secret=cipher.doFinal(record.copyOfRange(34,record.size))
        val key=SweepKey.fromBytes(secret,record[1]==1.toByte())
        if(!key.hash160().contentEquals(entry.hash) || key.compressed!=entry.compressed) { key.close(); error("Imported key does not match its record") }
        key
    }

    fun rename(entry: ChainKeyEntry, name: String) {
        val label=name.trim(); require(label.length in 1..40 && label.none { it.isISOControl() }) { "Use a name of 1–40 characters." }
        names.edit().putString(entry.id,label).apply()
    }
    fun remove(entry: ChainKeyEntry) = synchronized(monitor) {
        file(entry.id).delete(); names.edit().remove(entry.id).apply()
    }
}

/** A reviewed payment from an imported key. Single use, expires after two minutes. Public data only. */
internal data class ImportedChainPlan(val chain: Chain, val entry: ChainKeyEntry, val coins: List<SweepCoin>, val recipient: TwistAddress,
    val amount: Long, val change: Long, val changeAddress: TwistAddress, val fee: Long, val estimatedVbytes: Long, val rate: Long,
    val tip: Long, val createdAt: Long) {
    val outputs: List<Pair<ByteArray,Long>> get() = listOf(recipient.script to amount)+(if(change>0) listOf(changeAddress.script to change) else emptyList())
}

internal object ImportedChainSpend {
    val MAX_INPUTS=SpendPlanner.maxInputs(181L)
    fun dust(scriptBytes: Int) = when(scriptBytes) { 22 -> 294L; 23 -> 540L; 25 -> 546L; 34 -> 330L; else -> error("Unsupported address type") }
    private fun overhead(coins: List<SweepCoin>) = if(coins.any { it.source.script==SweepScript.P2WPKH }) 11L else 10L

    /**
     * Plans a payment from the key's confirmed coins: largest first, change back to the key's own address.
     * amount null = send everything (coins worth less than their own fee are left out), no change.
     */
    fun plan(found: SweepFound, entry: ChainKeyEntry, recipient: TwistAddress, amount: Long?, rate: Long, now: Long): ImportedChainPlan {
        require(rate in 1..1000)
        val change=entry.changeSource(found.chain).address
        val recipientDust=dust(recipient.script.size)
        val usable=found.coins.filter { it.output.claim.height>0 && (!it.output.coinbase || found.tip-it.output.claim.height+1>=100) }
            .sortedByDescending { it.output.claim.value }
        if(amount==null) {
            val chosen=usable.filter { it.output.claim.value>it.source.inputVbytes*rate }.take(MAX_INPUTS)
            require(chosen.isNotEmpty()) { "Insufficient confirmed funds including fee" }
            val total=chosen.fold(0L) { s,c -> Math.addExact(s,c.output.claim.value) }
            val vbytes=overhead(chosen)+chosen.sumOf { it.source.inputVbytes }+9L+recipient.script.size
            val fee=Math.multiplyExact(vbytes,rate)
            require(total-fee>=recipientDust) { "Insufficient confirmed funds including fee" }
            return ImportedChainPlan(found.chain,entry,chosen,recipient,total-fee,0,change,fee,vbytes,rate,found.tip,now)
        }
        require(amount in 1..MAX_WISPS && amount>=recipientDust) { "Recipient amount is below dust policy" }
        val chosen=mutableListOf<SweepCoin>(); var total=0L
        for(coin in usable) {
            chosen+=coin; require(chosen.size<=MAX_INPUTS) { "Too many small payments on this key for one send" }
            total=Math.addExact(total,coin.output.claim.value)
            val base=overhead(chosen)+chosen.sumOf { it.source.inputVbytes }+9L+recipient.script.size
            val withChange=base+9L+change.script.size
            val changeValue=total-amount-Math.multiplyExact(withChange,rate)
            if(changeValue>=dust(change.script.size))
                return ImportedChainPlan(found.chain,entry,chosen.toList(),recipient,amount,changeValue,change,Math.multiplyExact(withChange,rate),withChange,rate,found.tip,now)
            if(total>=Math.addExact(amount,Math.multiplyExact(base,rate)))
                return ImportedChainPlan(found.chain,entry,chosen.toList(),recipient,amount,0,change,total-amount,base,rate,found.tip,now)
        }
        error("Insufficient confirmed funds including fee")
    }

    fun prepare(chain: Chain, entry: ChainKeyEntry, recipient: TwistAddress, amount: Long?, rate: Long, now: Long): ImportedChainPlan =
        ChainNetwork.read(chain) { call -> plan(KeySweep.find(chain,entry.sources(chain),call),entry,recipient,amount,rate,now) }

    /** Re-checks the reviewed coins, signs with the decrypted key and broadcasts once. Never retried. */
    fun signAndSend(context: Context, plan: ImportedChainPlan, key: SweepKey, now: Long): ChainSendResult {
        require(now-plan.createdAt in 0..ChainSpend.REVIEW_LIFETIME_MS) { "The review expired after 2 minutes" }
        require(key.hash160().contentEquals(plan.entry.hash) && key.compressed==plan.entry.compressed) { "Wrong key for this payment" }
        require(plan.changeAddress.text==plan.entry.changeSource(plan.chain).address.text) { "Change address changed" }
        return ChainNetwork.withServer(plan.chain) { call ->
            val previous=HashMap<String,ByteArray>()
            plan.coins.groupBy { it.source.address.text }.forEach { (_,coins) ->
                val spend=ChainSpend.loadSpendable(call,coins.first().source.address)
                require(spend.tip>=plan.tip) { "Chain changed; review again" }
                coins.forEach { coin -> require(spend.outputs.any { it==coin.output }) { "A reviewed coin is no longer available; review again" } }
                previous.putAll(spend.previous)
            }
            val signed=key.withKey { ec -> KeySweep.signOutputs(plan.chain,plan.coins,plan.outputs,plan.fee,plan.estimatedVbytes,plan.rate,plan.tip,ec,previous) }
            ChainSpend.broadcast(context,plan.chain,signed,call)
        }
    }

    /** Balances for the coin page (public lookups only). */
    fun balance(chain: Chain, entry: ChainKeyEntry): SweepFound = ChainNetwork.read(chain) { call -> KeySweep.find(chain,entry.sources(chain),call) }
}

/**
 * Last known confirmed total of all imported keys per coin, kept on the phone so balances include imported keys at
 * once; refreshed whenever the coin is updated. Display only.
 */
internal object ImportedChainTotals {
    private fun prefs(context: Context)=context.getSharedPreferences("chain-imported-totals",Context.MODE_PRIVATE)
    fun read(context: Context, chain: Chain): Long = prefs(context).getLong(chain.name,0L).coerceAtLeast(0L)
    fun save(context: Context, chain: Chain, sats: Long) { prefs(context).edit().putLong(chain.name,sats.coerceAtLeast(0L)).apply() }
    /** Looks up every imported key on the coin (public data); keys that cannot be checked keep their last total. */
    fun refresh(context: Context, chain: Chain): Long {
        val entries=runCatching { ChainKeyVault(context).entries() }.getOrDefault(emptyList())
        if(entries.isEmpty()) { save(context,chain,0); return 0 }
        val total=entries.map { e -> runCatching { ImportedChainSpend.balance(chain,e).confirmed }.getOrNull() }
        if(total.any { it==null }) return read(context,chain)
        return total.sumOf { it!! }.also { save(context,chain,it) }
    }
}
