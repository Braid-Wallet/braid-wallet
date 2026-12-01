package org.twistcoin.wallet

import org.json.JSONObject

/** Public recovery metadata, separate from the secret phrase. No assumed registered coin type. */
internal data class RecoveryDescriptor(val coinType: Int, val receiveIssued: Int = 0, val changeIssued: Int = 0) {
    init { require(coinType >= 0 && receiveIssued in 0..1_000_000 && changeIssued in 0..1_000_000) }
    val accountPath: String get() = "m/84'/$coinType'/0'"
    fun withIssuedRange(indices: AddressIndices) = copy(receiveIssued=maxOf(receiveIssued,indices.receive),changeIssued=maxOf(changeIssued,indices.change))
    fun encode(): String {
        val version=if(receiveIssued==0 && changeIssued==0) 1 else 2
        val json=JSONObject().put("format", "twist-wallet-recovery")
        .put("version",version).put("genesis",ExplorerRepository.GENESIS)
        .put("mnemonic","BIP39-English-24").put("passphrase","empty")
        .put("script","P2WPKH").put("accountPath",accountPath)
        .put("coinType",coinType)
        if(version==2) json.put("receiveIssued",receiveIssued).put("changeIssued",changeIssued)
        return json.toString()
    }
    companion object {
        fun decode(text: String): RecoveryDescriptor {
            require(text.length <= 4096)
            val json = JSONObject(text)
            val version=exactLong(json,"version")
            require(json.getString("format") == "twist-wallet-recovery" && version in 1..2)
            require(version==2L || (!json.has("receiveIssued") && !json.has("changeIssued")))
            require(json.getString("genesis") == ExplorerRepository.GENESIS)
            require(json.getString("mnemonic") == "BIP39-English-24" && json.getString("passphrase") == "empty")
            require(json.getString("script") == "P2WPKH")
            val descriptor = RecoveryDescriptor(Math.toIntExact(exactLong(json,"coinType")),
                if(version==2L) Math.toIntExact(exactLong(json,"receiveIssued")) else 0,
                if(version==2L) Math.toIntExact(exactLong(json,"changeIssued")) else 0)
            require(json.getString("accountPath") == descriptor.accountPath)
            return descriptor
        }
    }
}
