package org.twistcoin.wallet

import java.io.File
import org.json.JSONObject
import org.junit.Test
import org.junit.Assume.assumeTrue

/** Opt-in bridge: only the isolated Core harness supplies these public fixture files. */
class CoreRegtestBridgeTest {
    @Test fun signCurrentIsolatedRegtestFunding() {
        val input = System.getenv("TWIST_REGTEST_FUNDING")
        val output = System.getenv("TWIST_REGTEST_SIGNED")
        val words = WalletEntropy.recoveryWords(ByteArray(32)) // public disposable fixture
        val owner = WalletDerivation.address(words,8433,0,0)
        System.getenv("TWIST_REGTEST_SCRIPT")?.let { File(it).writeText(owner.scriptHex) }
        assumeTrue(input != null && output != null)
        val funding = JSONObject(File(input!!).readText())
        require(funding.getString("chain") == "regtest")
        val descriptor = RecoveryDescriptor(8433)
        require(funding.getString("script") == owner.scriptHex)
        val raw = funding.getString("raw").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val id = funding.getString("fundingTxid")
        val index = funding.getInt("index")
        val value = funding.getBigDecimal("amount").movePointRight(8).longValueExact()
        val tip = funding.getLong("tip")
        val verified = PreviousOutputVerifier.verify(OutputClaim(id,index,value,1),raw,owner,tip)
        val recipient = WalletDerivation.address(words,8433,0,1)
        val change = WalletDerivation.address(words,8433,1,0)
        val plan = SpendPlanner.plan(listOf(verified),tip,10_000,2,recipient.script.size)
        val signed = WalletSpendSigner.sign(words,descriptor,plan,recipient,0,change,
            mapOf((id to index) to KeyLocation(0,0)),mapOf(id to raw),tip,2)
        File(output!!).writeText(signed.joinToString("") { "%02x".format(it.toInt() and 255) })
        // Keep all policy-valid fields but alter the reviewed destination amount after signing.
        val tampered = org.bitcoinj.core.Transaction(org.bitcoinj.params.MainNetParams.get(),signed)
        tampered.getOutput(0).value = org.bitcoinj.core.Coin.valueOf(10_001)
        File(output+".tampered").writeText(tampered.bitcoinSerialize().joinToString("") { "%02x".format(it.toInt() and 255) })
    }
}
