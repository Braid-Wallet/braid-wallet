package org.twistcoin.wallet

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.common.BitMatrix

object PublicAddressQr {
    fun encode(address: String): BitMatrix = QRCodeWriter().encode(
        TwistAddress.parse(address).text, BarcodeFormat.QR_CODE, 512, 512)
    /** Any address already validated by the caller (TwistCoin, Bitcoin or Bitcoin Cash). */
    fun encodeText(address: String): BitMatrix = QRCodeWriter().encode(address.trim(), BarcodeFormat.QR_CODE, 512, 512)
}
