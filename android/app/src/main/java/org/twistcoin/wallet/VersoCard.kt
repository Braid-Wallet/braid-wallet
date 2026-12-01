package org.twistcoin.wallet

import org.bitcoinj.core.ECKey
import org.bitcoinj.core.Utils
import java.math.BigInteger
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Verso cards (versocards.com, 2014): a plastic Bitcoin card whose private side holds a password-encrypted seed.
 * Follows Verso's own open-source code (VersoSolutions/VersoLib-JS and BitcoinLib-JS), checked against it:
 *
 *  private QR = base94(version) " " base94(cardKey, 16 bytes) " " base94(encSeed, 32 bytes) " " base94(pubHash, 20 bytes)
 *  userKey    = PBKDF2-HMAC-SHA1(password as UTF-8, salt = SHA256(cardKey), 500 rounds, 32 bytes)
 *  seed       = AES-256-CTR(encSeed, userKey, iv = SHA256(SHA256(cardKey))[0..16])   (CryptoJS counter: last word only)
 *  key        = BIP32 child m/0' of the seed's master key; uncompressed; its address hash must equal pubHash.
 *
 * Only Verso Silver (version 0) can be opened offline. Verso Gold (version 1) also needed a share held on Verso's
 * server, which no longer exists. Everything stays in memory on the phone; nothing is sent anywhere.
 */
internal object VersoCard {
    private const val TABLE="!\"#\$%&'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_`abcdefghijklmnopqrstuvwxyz{|}~"
    private val N: BigInteger = ECKey.CURVE.n

    sealed class Kind { object Silver : Kind(); object Gold : Kind() }
    class Parsed internal constructor(val kind: Kind, internal val cardKey: ByteArray, internal val encSeed: ByteArray, val pubHash: ByteArray) {
        /** The card's Bitcoin address (the one printed on its public side). */
        val address: String get() = org.bitcoinj.core.Base58.encodeChecked(0,pubHash)
    }

    /** Reads a Verso private-side QR, or null if the text is not one. */
    fun parse(text: String): Parsed? = runCatching {
        val parts=text.split(" ")
        if(parts.size!=4 || parts.any { it.isEmpty() || it.any { c -> c !in TABLE } }) return null
        val items=parts.map(::base94)
        require(items[0].size==1)
        val kind=when(items[0][0].toInt()) { 0 -> Kind.Silver; 1 -> Kind.Gold; else -> return null }
        require(items[1].size==16 && items[2].size==32 && items[3].size==20)
        Parsed(kind,items[1],items[2],items[3])
    }.getOrNull()

    /** The card's private key if the password is right, otherwise null. Silver cards only. */
    fun unlock(card: Parsed, password: String): SweepKey? {
        require(card.kind==Kind.Silver) { "Verso Gold cards needed Verso's server to unlock, which no longer exists." }
        val salt=sha256(card.cardKey)
        val iv=sha256(sha256(card.cardKey)).copyOf(16)
        val userKey=pbkdf2Sha1(password.toByteArray(Charsets.UTF_8),salt,500,32)
        val seed=aesCtrCryptoJs(card.encSeed,userKey,iv)
        userKey.fill(0)
        try {
            val master=hmacSha512("Bitcoin seed".toByteArray(),seed)
            val masterKey=BigInteger(1,master.copyOf(32))
            require(masterKey.signum()>0 && masterKey<N)
            val chain=master.copyOfRange(32,64)
            master.fill(0)
            var index=0x80000000L
            while(true) {
                val data=byteArrayOf(0)+unsigned32(masterKey)+byteArrayOf((index ushr 24).toByte(),(index ushr 16).toByte(),(index ushr 8).toByte(),index.toByte())
                val i=hmacSha512(chain,data)
                data.fill(0)
                val il=BigInteger(1,i.copyOf(32)); i.fill(0)
                val child=il.add(masterKey).mod(N)
                if(il<N && child.signum()!=0) {
                    val bytes=unsigned32(child)
                    val hash=Utils.sha256hash160(ECKey.fromPrivate(bytes,false).pubKey)
                    if(!hash.contentEquals(card.pubHash)) { bytes.fill(0); return null }
                    return SweepKey.fromBytes(bytes,false)
                }
                index++
            }
        } finally { seed.fill(0) }
    }

    private fun base94(s: String): ByteArray {
        var value=BigInteger.ZERO; var place=BigInteger.ONE; var zeros=0
        val base=BigInteger.valueOf(94)
        for(c in s.reversed()) {
            value=value.add(place.multiply(BigInteger.valueOf(TABLE.indexOf(c).toLong())))
            place=place.multiply(base)
            zeros=if(c==TABLE[0]) zeros+1 else 0
        }
        var bytes=value.toByteArray()
        if(bytes.size>1 && bytes[0]==0.toByte()) bytes=bytes.copyOfRange(1,bytes.size)
        if(bytes.size>1 || bytes[0]!=0.toByte()) bytes=ByteArray(zeros)+bytes
        return bytes
    }
    private fun unsigned32(v: BigInteger): ByteArray {
        val raw=v.toByteArray()
        return when {
            raw.size==32 -> raw
            raw.size>32 -> raw.copyOfRange(raw.size-32,raw.size)
            else -> ByteArray(32-raw.size)+raw
        }
    }
    private fun sha256(b: ByteArray)=MessageDigest.getInstance("SHA-256").digest(b)
    private fun hmacSha512(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(key,"HmacSHA512")) }.doFinal(data)
    /** PBKDF2 written out (Android's built-in PBKDF2 has differed between versions in how it reads passwords). */
    private fun pbkdf2Sha1(password: ByteArray, salt: ByteArray, rounds: Int, length: Int): ByteArray {
        require(password.isNotEmpty()) { "Enter the card's password." }
        val mac=Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(password,"HmacSHA1")) }
        val out=ByteArray(length); var block=1; var written=0
        while(written<length) {
            mac.update(salt); mac.update(byteArrayOf((block ushr 24).toByte(),(block ushr 16).toByte(),(block ushr 8).toByte(),block.toByte()))
            var u=mac.doFinal(); val t=u.copyOf()
            repeat(rounds-1) { u=mac.doFinal(u); for(k in t.indices) t[k]=(t[k].toInt() xor u[k].toInt()).toByte() }
            val n=minOf(t.size,length-written); System.arraycopy(t,0,out,written,n); written+=n; block++
            t.fill(0); u.fill(0)
        }
        password.fill(0)
        return out
    }
    /** AES-CTR exactly as CryptoJS does it: the counter is the IV with only its last 32-bit word incremented. */
    private fun aesCtrCryptoJs(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val aes=Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES")) }
        val out=ByteArray(data.size)
        var offset=0; var counter=0L
        val last=((iv[12].toLong() and 255) shl 24) or ((iv[13].toLong() and 255) shl 16) or ((iv[14].toLong() and 255) shl 8) or (iv[15].toLong() and 255)
        while(offset<data.size) {
            val word=(last+counter) and 0xFFFFFFFFL
            val block=iv.copyOf().also { it[12]=(word ushr 24).toByte(); it[13]=(word ushr 16).toByte(); it[14]=(word ushr 8).toByte(); it[15]=word.toByte() }
            val stream=aes.doFinal(block)
            for(k in 0 until minOf(16,data.size-offset)) out[offset+k]=(data[offset+k].toInt() xor stream[k].toInt()).toByte()
            stream.fill(0); offset+=16; counter++
        }
        return out
    }
}
