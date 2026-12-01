package org.twistcoin.wallet

import android.content.Context
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class PrivateKeyQrTest {
    @Test fun scannedDisposableWifProducesSamePreviewForBothCompressionFormats() {
        for(compressed in listOf(true,false)) ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=2 },compressed).use { original ->
            val qr=QRCodeWriter().encode(original.exportWif(),BarcodeFormat.QR_CODE,320,320)
            val pixels=IntArray(qr.width*qr.height) { i -> if(qr[i%qr.width,i/qr.width]) 0xff000000.toInt() else 0xffffffff.toInt() }
            val decoded=QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(qr.width,qr.height,pixels))))
            ImportedPrivateKey.parse(decoded.text).use { scanned ->
                assertEquals(original.address(ImportedAddressKind.LEGACY).text,scanned.address(ImportedAddressKind.LEGACY).text)
                if(compressed) assertEquals(original.address(ImportedAddressKind.NATIVE).text,scanned.address(ImportedAddressKind.NATIVE).text)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { ImportedPrivateKey.parse(TwistAddress.EXAMPLE_ADDRESS) }
        assertThrows(IllegalArgumentException::class.java) { ImportedPrivateKey.parse("twistcoin:"+TwistAddress.EXAMPLE_ADDRESS) }
    }
    @Test fun scannerUsesInternalSecureActivityWithoutBarcodeImageSaving() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val intent=PrivateKeyCaptureActivity.options().createScanIntent(context)
        assertEquals(PrivateKeyCaptureActivity::class.java.name,intent.component!!.className)
        assertFalse(intent.getBooleanExtra(com.google.zxing.client.android.Intents.Scan.BARCODE_IMAGE_ENABLED,true))
        val controller=Robolectric.buildActivity(PrivateKeyCaptureActivity::class.java,intent).create()
        assertTrue(controller.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        controller.destroy()
    }
    @Test fun allowScreenCaptureIsTemporaryAndOffByDefault() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        assertFalse(ScreenCapture.allowed)
        assertEquals(androidx.compose.ui.window.SecureFlagPolicy.SecureOn,ScreenCapture.policy)
        try {
            ScreenCapture.allowed=true
            assertEquals(androidx.compose.ui.window.SecureFlagPolicy.SecureOff,ScreenCapture.policy)
            val controller=Robolectric.buildActivity(PrivateKeyCaptureActivity::class.java,PrivateKeyCaptureActivity.options().createScanIntent(context)).create()
            assertTrue(controller.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0)
            controller.destroy()
        } finally { ScreenCapture.allowed=false }
    }
}
