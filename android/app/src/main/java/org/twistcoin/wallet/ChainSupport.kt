package org.twistcoin.wallet

import android.content.Context
import android.util.AtomicFile
import org.bitcoinj.core.Base58
import org.bitcoinj.core.Bech32
import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.DeterministicKey
import org.bitcoinj.crypto.HDKeyDerivation
import org.bitcoinj.crypto.MnemonicCode
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Extra coins held with the same 24 recovery words, each on its standard path so other wallets can restore them:
 * Bitcoin m/84'/0'/0' (native SegWit, as BlueWallet/Electrum/Sparrow) and Bitcoin Cash m/44'/145'/0' (as Electron Cash).
 * TwistCoin keeps its own existing code path and is not represented here.
 */
internal enum class Chain(val symbol: String, val title: String, val purpose: Int, val coinType: Int,
                          val splitBlockHash: String, val servers: List<FulcrumEndpoint>, val dust: Long,
                          val laterCheckpoint: Pair<Int,String>? = null) {
    BTC("BTC","Bitcoin",84,0,"00000000000000000019f112ec0a9982926f1258cdcc558dd7c3b7e5dc7fa148",
        listOf(FulcrumEndpoint("electrum.blockstream.info"),FulcrumEndpoint("electrum.petrkr.net"),
            FulcrumEndpoint("btc-electrum.cakewallet.com"),FulcrumEndpoint("mainnet.nunchuk.io",52002)),294),
    BCH("BCH","Bitcoin Cash",44,145,"000000000000000000651ef99cb9fcbe0dadde1d424bd9f15ff20136191a5eec",
        listOf(FulcrumEndpoint("bch.imaginary.cash"),FulcrumEndpoint("electrum.imaginary.cash"),FulcrumEndpoint("bch.loping.net"),
            FulcrumEndpoint("fulcrum.greyh.at"),FulcrumEndpoint("blackie.c3-soft.com"),FulcrumEndpoint("cashnode.bch.ninja"),
            FulcrumEndpoint("bch0.kister.net"),FulcrumEndpoint("electron.jochen-hoenicke.de",51002)),546,
        // Block 700000 (2021, after the Bitcoin SV and eCash splits); all 8 servers above returned this hash.
        700000 to "000000000000000003d908ba7463fd154902eda89ac015a2e2630f4130674e77");
    val accountPath: String get() = "m/$purpose'/$coinType'/0'"
    /** Bitcoin weighs SegWit data (virtual bytes); Bitcoin Cash charges per plain byte. */
    val feeUnit: String get() = if(this==BTC) "sat/vB" else "sat/byte"
    companion object {
        /** Bitcoin and Bitcoin Cash share their genesis block; height 478559 is the first block after the 2017 split. */
        const val GENESIS = "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f"
        const val SPLIT_HEIGHT = 478559
    }
}

/** Address encoding for Bitcoin (bech32 "bc", base58) and Bitcoin Cash (CashAddr only for payments). */
internal object ChainAddress {
    fun fromPublicKey(chain: Chain, pubkey: ByteArray): TwistAddress {
        require(pubkey.size == 33 && pubkey[0].toInt() in 2..3)
        val hash = org.bitcoinj.core.Utils.sha256hash160(pubkey)
        return when(chain) {
            Chain.BTC -> TwistAddress(Bech32.encode(Bech32.Encoding.BECH32,"bc",byteArrayOf(0)+toFive(hash)),byteArrayOf(0,0x14)+hash,"Native SegWit")
            Chain.BCH -> TwistAddress(CashAddr.encode(0,hash),p2pkh(hash),"Legacy")
        }
    }
    /** Display text for an output script, or null for scripts this wallet does not name. */
    fun fromScript(chain: Chain, script: ByteArray): String? = runCatching {
        when {
            script.size==25 && script[0]==0x76.toByte() && script[1]==0xa9.toByte() && script[2]==0x14.toByte() && script[23]==0x88.toByte() && script[24]==0xac.toByte() ->
                if(chain==Chain.BCH) CashAddr.encode(0,script.copyOfRange(3,23)) else Base58.encodeChecked(0,script.copyOfRange(3,23))
            script.size==23 && script[0]==0xa9.toByte() && script[1]==0x14.toByte() && script[22]==0x87.toByte() ->
                if(chain==Chain.BCH) CashAddr.encode(1,script.copyOfRange(2,22)) else Base58.encodeChecked(5,script.copyOfRange(2,22))
            chain==Chain.BTC && script.size in listOf(22,34) && script[0]==0.toByte() && script[1].toInt()==script.size-2 ->
                Bech32.encode(Bech32.Encoding.BECH32,"bc",byteArrayOf(0)+toFive(script.copyOfRange(2,script.size)))
            chain==Chain.BTC && script.size==34 && script[0]==0x51.toByte() && script[1]==0x20.toByte() ->
                Bech32.encode(Bech32.Encoding.BECH32M,"bc",byteArrayOf(1)+toFive(script.copyOfRange(2,34)))
            else -> null
        }
    }.getOrNull()

    /**
     * Bitcoin Cash payments accept CashAddr only by default: an old-style "1…"/"3…" address looks the same on both chains,
     * and a Bitcoin address pasted by mistake would lose the coins. allowLegacy is for tests and explicit conversions.
     */
    fun parse(chain: Chain, input: String, allowLegacy: Boolean = false): TwistAddress {
        val raw = input.trim()
        if(chain==Chain.BCH) require(!raw.lowercase(Locale.ROOT).startsWith("bitcoin:")) { "This is a Bitcoin payment link, not Bitcoin Cash." }
        if(chain==Chain.BTC) require(!raw.lowercase(Locale.ROOT).startsWith("bitcoincash:")) { "This is a Bitcoin Cash address, not Bitcoin." }
        val text = raw.let { if(it.lowercase(Locale.ROOT).startsWith("bitcoin:")) it.substring(8).substringBefore('?') else it }
        require(text.length in 26..112) { "Enter a ${chain.title} address." }
        if(chain==Chain.BCH && (text.contains(':') || text.first().lowercaseChar() in setOf('q','p'))) {
            val (type,hash) = CashAddr.decode(text)
            return if(type==0) TwistAddress(CashAddr.encode(0,hash),p2pkh(hash),"Legacy") else TwistAddress(CashAddr.encode(1,hash),p2sh(hash),"Script")
        }
        if(chain==Chain.BTC && text.lowercase(Locale.ROOT).startsWith("bc1")) {
            val decoded = Bech32.decode(text)
            require(decoded.hrp == "bc" && decoded.data.isNotEmpty()) { "This is not a Bitcoin address." }
            val version = decoded.data[0].toInt()
            require(version in 0..1) { "This Bitcoin address type is not supported." }
            require(decoded.encoding == if(version==0) Bech32.Encoding.BECH32 else Bech32.Encoding.BECH32M) { "Incorrect address checksum type." }
            val program = fromFive(decoded.data.copyOfRange(1,decoded.data.size))
            require(if(version==0) program.size==20 || program.size==32 else program.size==32) { "Invalid address length." }
            return TwistAddress(text.lowercase(Locale.ROOT),byteArrayOf(if(version==0) 0 else 0x51,program.size.toByte())+program,
                if(version==1) "Taproot" else if(program.size==20) "Native SegWit" else "SegWit script")
        }
        if(chain==Chain.BCH) require(allowLegacy) { "Use the Bitcoin Cash address format (bitcoincash:q…). Old-style addresses are not accepted, to avoid sending to a Bitcoin address by mistake." }
        val payload = Base58.decodeChecked(text)
        require(payload.size == 21) { "Invalid address length." }
        val hash = payload.copyOfRange(1,21)
        return when(payload[0].toInt() and 255) {
            0 -> if(chain==Chain.BCH) TwistAddress(CashAddr.encode(0,hash),p2pkh(hash),"Legacy") else TwistAddress(text,p2pkh(hash),"Legacy")
            5 -> if(chain==Chain.BCH) TwistAddress(CashAddr.encode(1,hash),p2sh(hash),"Script") else TwistAddress(text,p2sh(hash),"Script")
            else -> throw IllegalArgumentException("This is not a ${chain.title} address.")
        }
    }
    /** Which supported chain an address belongs to, if it can be told from its format alone (bc1/bitcoincash:/tw1). */
    /** Which coin a scanned/pasted text is for. Plain old-style 1…/3… addresses (paper wallets, block explorers) are Bitcoin. */
    fun guess(text: String): Chain? = text.trim().lowercase(Locale.ROOT).let { when {
        it.startsWith("bc1") || it.startsWith("bitcoin:") -> Chain.BTC
        it.startsWith("bitcoincash:") || (it.length in 42..43 && (it.startsWith("q") || it.startsWith("p"))) -> Chain.BCH
        runCatching { parse(Chain.BTC,text.trim().substringBefore('?')) }.isSuccess -> Chain.BTC
        else -> null } }

    internal fun p2pkh(hash: ByteArray) = byteArrayOf(0x76,0xa9.toByte(),0x14)+hash+byteArrayOf(0x88.toByte(),0xac.toByte())
    internal fun p2sh(hash: ByteArray) = byteArrayOf(0xa9.toByte(),0x14)+hash+byteArrayOf(0x87.toByte())
    internal fun toFive(bytes: ByteArray): ByteArray = convertBits(bytes.map { it.toInt() and 255 },8,5,true).map { it.toByte() }.toByteArray()
    internal fun fromFive(symbols: ByteArray): ByteArray = convertBits(symbols.map { it.toInt() and 255 },5,8,false).map { it.toByte() }.toByteArray()
    internal fun convertBits(data: List<Int>, from: Int, to: Int, pad: Boolean): List<Int> {
        var acc=0; var bits=0; val out=ArrayList<Int>(); val max=(1 shl to)-1
        data.forEach { value -> require(value shr from == 0); acc=(acc shl from) or value; bits+=from
            while(bits>=to) { bits-=to; out.add((acc shr bits) and max) } ; acc=acc and ((1 shl bits)-1) }
        if(pad) { if(bits>0) out.add((acc shl (to-bits)) and max) } else require(bits<from && ((acc shl (to-bits)) and max)==0) { "Invalid padding" }
        return out
    }
}

/** CashAddr (Bitcoin Cash address format), per the bitcoincash.org cashaddr specification. 160-bit hashes only. */
internal object CashAddr {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private const val PREFIX = "bitcoincash"
    private val GENERATORS = longArrayOf(0x98f2bc8e61L,0x79b76d99e2L,0xf33e5fb3c4L,0xae2eabe2a8L,0x1e4f43e470L)
    private fun polymod(values: List<Int>): Long {
        var c=1L
        values.forEach { d -> val c0=(c ushr 35).toInt(); c=((c and 0x07ffffffffL) shl 5) xor d.toLong()
            for(i in 0 until 5) if((c0 shr i) and 1 == 1) c=c xor GENERATORS[i] }
        return c xor 1L
    }
    private fun prefixData() = PREFIX.map { it.code and 31 }+0
    /** type 0 = P2PKH, 1 = P2SH. */
    fun encode(type: Int, hash: ByteArray): String {
        require(type in 0..1 && hash.size==20)
        val payload=ChainAddress.convertBits(listOf(type shl 3)+hash.map { it.toInt() and 255 },8,5,true)
        val check=polymod(prefixData()+payload+List(8) { 0 })
        val checksum=(0 until 8).map { ((check ushr (5*(7-it))) and 31).toInt() }
        return PREFIX+":"+(payload+checksum).joinToString("") { CHARSET[it].toString() }
    }
    fun decode(input: String): Pair<Int,ByteArray> {
        val trimmed=input.trim()
        require(trimmed==trimmed.lowercase(Locale.ROOT) || trimmed==trimmed.uppercase(Locale.ROOT)) { "Mixed-case address." }
        val text=trimmed.lowercase(Locale.ROOT)
        val body=if(text.contains(':')) { require(text.substringBefore(':')==PREFIX) { "This is not a Bitcoin Cash address." }; text.substringAfter(':') } else text
        require(body.length==42) { "Invalid Bitcoin Cash address length." }
        val values=body.map { c -> CHARSET.indexOf(c).also { require(it>=0) { "Invalid character in address." } } }
        require(polymod(prefixData()+values)==0L) { "Address checksum does not match." }
        val bytes=ChainAddress.convertBits(values.dropLast(8),5,8,false)
        require(bytes.size==21) { "Invalid Bitcoin Cash address length." }
        val version=bytes[0]
        require(version==0 || version==8) { "This Bitcoin Cash address type is not supported." }
        return (version shr 3) to bytes.drop(1).map { it.toByte() }.toByteArray()
    }
}

/** Public account (xpub) for one extra chain; derives receiving (branch 0) and change (branch 1) addresses. */
internal class ChainAccount(val chain: Chain, private val account: DeterministicKey) {
    init { require(account.isPubKeyOnly) }
    fun address(branch: Int, index: Int): TwistAddress {
        require(branch in 0..1 && index in 0..1_000_000)
        val child=HDKeyDerivation.deriveChildKey(HDKeyDerivation.deriveChildKey(account,ChildNumber(branch,false)),ChildNumber(index,false))
        return ChainAddress.fromPublicKey(chain,child.pubKey)
    }
    fun encode(): String = account.serializePubB58(org.bitcoinj.params.MainNetParams.get())
    companion object {
        fun decode(chain: Chain, value: String): ChainAccount {
            require(value.length in 100..120 && value.startsWith("xpub"))
            return ChainAccount(chain,DeterministicKey.deserializeB58(value,org.bitcoinj.params.MainNetParams.get()).dropParent())
        }
        fun fromWords(chain: Chain, words: List<String>): ChainAccount {
            MnemonicCode.INSTANCE.check(words)
            val seed=MnemonicCode.toSeed(words,"")
            try {
                var key=HDKeyDerivation.createMasterPrivateKey(seed)
                listOf(ChildNumber(chain.purpose,true),ChildNumber(chain.coinType,true),ChildNumber(0,true)).forEach { key=HDKeyDerivation.deriveChildKey(key,it) }
                return ChainAccount(chain,key.dropPrivateBytes().dropParent())
            } finally { seed.fill(0) }
        }
        /** Private key for one address, scoped to the operation (used only when signing). */
        fun <T> withSigningKey(chain: Chain, words: List<String>, branch: Int, index: Int, operation: (org.bitcoinj.core.ECKey)->T): T {
            require(branch in 0..1 && index >= 0)
            MnemonicCode.INSTANCE.check(words)
            val seed=MnemonicCode.toSeed(words,"")
            try {
                var key=HDKeyDerivation.createMasterPrivateKey(seed)
                listOf(ChildNumber(chain.purpose,true),ChildNumber(chain.coinType,true),ChildNumber(0,true),ChildNumber(branch,false),ChildNumber(index,false))
                    .forEach { key=HDKeyDerivation.deriveChildKey(key,it) }
                return operation(key)
            } finally { seed.fill(0) }
        }
    }
}

/** Public extended keys for the extra chains, kept on this phone (no private data). Created once with one phone unlock. */
internal class ChainAccountStore(context: Context) {
    private val file=AtomicFile(File(context.noBackupFilesDir,"chain-accounts.json"))
    fun read(chain: Chain): ChainAccount? = runCatching {
        val json=JSONObject(String(file.readFully(),Charsets.UTF_8))
        ChainAccount.decode(chain,json.getString(chain.name))
    }.getOrNull()
    fun ready(): Boolean = Chain.values().all { read(it)!=null }
    fun saveFromWords(words: List<String>) {
        val json=JSONObject(); Chain.values().forEach { json.put(it.name,ChainAccount.fromWords(it,words).encode()) }
        val output=file.startWrite()
        try { output.write(json.toString().toByteArray(Charsets.UTF_8)); file.finishWrite(output) }
        catch(error: Exception) { file.failWrite(output); throw error }
    }
}
