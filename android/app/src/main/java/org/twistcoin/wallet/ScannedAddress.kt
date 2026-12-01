package org.twistcoin.wallet

/** Accept only a public mainnet address. Never retain or echo rejected QR contents. */
fun scannedAddress(contents: String): String? {
    if (contents.length > 128) return null
    return runCatching { TwistAddress.parse(contents).text }.getOrNull()
}
