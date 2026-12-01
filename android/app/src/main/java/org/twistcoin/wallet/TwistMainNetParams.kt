package org.twistcoin.wallet

import org.bitcoinj.core.Block
import org.bitcoinj.core.Coin
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.Utils
import org.bitcoinj.params.AbstractBitcoinNetParams
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Consensus constants from pinned TwistCoin Core chainparams, never Bitcoin defaults. */
internal class TwistMainNetParams : AbstractBitcoinNetParams() {
    init {
        id = "org.twistcoin.production"
        packetMagic = 0x7f87c069L
        port = 8433
        interval = 144
        targetTimespan = 144 * 120
        maxTarget = Utils.decodeCompactBits(0x1e0ffff0L)
        addressHeader = 65
        p2shHeader = 63
        dumpedPrivateKeyHeader = 193
        segwitAddressHrp = "tw"
        spendableCoinbaseDepth = 100
        subsidyDecreaseBlockCount = 525600
        bip32HeaderP2PKHpub = 0x7e5d5a89
        bip32HeaderP2PKHpriv = 0x7e5c654a
        // The app does not export extended keys. Core defines one pair of Twist prefixes.
        bip32HeaderP2WPKHpub = bip32HeaderP2PKHpub
        bip32HeaderP2WPKHpriv = bip32HeaderP2PKHpriv
        majorityWindow = 1000
        majorityEnforceBlockUpgrade = 750
        majorityRejectBlockOutdated = 950
        dnsSeeds = arrayOf("node.twistcoin.org", "node1.twistcoin.org", "node2.twistcoin.org")
        addrSeeds = intArrayOf()
        val header = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(204801).put(ByteArray(32))
            .put(Sha256Hash.wrap("cd8d535e2a83f619cf7ba92fcf7d2845266abdee9bfc43ea6e14c5aef3f1860d").reversedBytes)
            .putInt(1786825636).putInt(0x1b01cde6).putInt(1923790317).array()
        genesisBlock = getDefaultSerializer().makeBlock(header, 0, header.size)
        require(genesisBlock.hashAsString == ExplorerRepository.GENESIS)
    }
    override fun getGenesisBlock(): Block = genesisBlock
    override fun getPaymentProtocolId(): String = "twist"
    override fun getUriScheme(): String = "twist"
    override fun getBlockInflation(height: Int): Coin = Coin.valueOf(2_000_000_000L).shiftRight(height / 525600)
}
