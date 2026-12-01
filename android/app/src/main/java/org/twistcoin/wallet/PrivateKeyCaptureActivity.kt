package org.twistcoin.wallet

import android.os.Bundle
import android.view.WindowManager
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.ScanOptions

/** Private QR scanning stays inside the app, with screenshots and barcode-image saving disabled. */
class PrivateKeyCaptureActivity : CaptureActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        if(!ScreenCapture.allowed) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
    }
    companion object {
        internal fun options(prompt: String = "Scan a private key QR code") = ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setCaptureActivity(PrivateKeyCaptureActivity::class.java)
            .setPrompt(prompt)
            .setBeepEnabled(false).setBarcodeImageEnabled(false).setOrientationLocked(false)
            .addExtra(com.google.zxing.client.android.Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG,false)
    }
}
