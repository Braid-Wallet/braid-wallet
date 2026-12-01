package org.twistcoin.wallet

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.journeyapps.barcodescanner.ScanOptions
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class WalletExternalScreenTest {
    @After fun reset() { WalletExternalScreen.finish() }
    @Test fun credentialReturnAndCameraCancellationEndPendingScreen() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val credentials=WalletCredentialContract()
        credentials.createIntent(context,Intent("test-unlock"))
        assertTrue(WalletExternalScreen.pending)
        assertEquals(Activity.RESULT_CANCELED,credentials.parseResult(Activity.RESULT_CANCELED,null).resultCode)
        assertFalse(WalletExternalScreen.pending)
        val scanner=WalletScanContract()
        scanner.createIntent(context,ScanOptions())
        assertTrue(WalletExternalScreen.pending)
        scanner.parseResult(Activity.RESULT_CANCELED,null)
        assertFalse(WalletExternalScreen.pending)
    }
}
