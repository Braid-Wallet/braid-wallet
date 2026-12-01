package org.twistcoin.wallet

import org.bitcoinj.core.*
import org.bitcoinj.params.MainNetParams
import org.bitcoinj.script.Script
import org.junit.Test
import org.junit.Assert.*
import java.math.BigInteger

class WitnessReferenceTest {
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    // Published public-domain BIP143 native P2WPKH vector; never used as a real wallet.
    @Test fun publishedWitnessDigestAndSignatureMatch() {
        val raw = bytes("0100000002fff7f7881a8099afa6940d42d1e7f6362bec38171ea3edf433541db4e4ad969f0000000000eeffffffef51e1b804cc89d182d279655c3aa89e815b1b309fe287d9b2b55d57b90ec68a0100000000ffffffff02202cb206000000001976a9148280b37df378db99f66f85c95a783a76ac7a6d5988ac9093510d000000001976a9143bde42dbee7e4dbe6a21b2d50ce2f0167faa815988ac11000000")
        val transaction = Transaction(MainNetParams.get(),raw)
        val script = Script(bytes("76a9141d0f172a0ecb48aee1be1f2687d2963ae33f71a188ac"))
        val amount = Coin.valueOf(600_000_000)
        val hash = transaction.hashForWitnessSignature(1,script,amount,Transaction.SigHash.ALL,false)
        assertEquals("c37af31116d1b27caf68aae9e3ac82f1477929014d5b917657d0eb49478cb670",hash.toString())
        val key = ECKey.fromPrivate(BigInteger("619c335025c7f4012e556c2a58b2506e30b8511b53ade95ea316fd8c3286feb9",16))
        val signature = transaction.calculateWitnessSignature(1,key,script,amount,Transaction.SigHash.ALL,false)
        assertArrayEquals(bytes("304402203609e17b84f6a7d30c80bfa610b5b4542f32a8a0d5447a12fb1366d7f01cc44a0220573a954c4518331561406f90300e8f3358f51928d43c212a8caed02de67eebee01"),signature.encodeToBitcoin())
        assertNotEquals(hash,transaction.hashForWitnessSignature(1,script,Coin.valueOf(600_000_001),Transaction.SigHash.ALL,false))
        transaction.getOutput(0).value = Coin.valueOf(transaction.getOutput(0).value.value+1)
        assertNotEquals(hash,transaction.hashForWitnessSignature(1,script,amount,Transaction.SigHash.ALL,false))
    }
}
