package org.twistcoin.wallet

import org.junit.Test
import org.junit.Assert.*
import org.bitcoinj.core.Base58
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

class PublicAddressQrTest {
    @Test fun generatedQrDecodesToExactCanonicalPublicAddress() {
        listOf(TwistAddress.EXAMPLE_ADDRESS, TwistAddress.EXAMPLE_ADDRESS.uppercase(), Base58.encodeChecked(65,ByteArray(20))).forEach { address ->
            val matrix = PublicAddressQr.encode(address)
            val pixels = IntArray(matrix.width * matrix.height) { i -> if (matrix[i % matrix.width,i / matrix.width]) 0xff000000.toInt() else 0xffffffff.toInt() }
            val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(matrix.width,matrix.height,pixels)))
            assertEquals(TwistAddress.parse(address).text,QRCodeReader().decode(bitmap).text)
        }
    }
    @Test fun invalidAddressCannotProduceReceiveCode() {
        assertThrows(Exception::class.java) { PublicAddressQr.encode("not-an-address") }
    }
}
