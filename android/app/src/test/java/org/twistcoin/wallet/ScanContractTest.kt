package org.twistcoin.wallet

import android.app.Activity
import android.content.Intent
import com.journeyapps.barcodescanner.ScanContract
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26,35])
class ScanContractTest {
    @Test fun resultContractHandlesCancellationAndPublicResult() {
        val contract = ScanContract()
        assertNull(contract.parseResult(Activity.RESULT_CANCELED, null).contents)
        val result = contract.parseResult(Activity.RESULT_OK,
            Intent().putExtra("SCAN_RESULT", TwistAddress.EXAMPLE_ADDRESS).putExtra("SCAN_RESULT_FORMAT", "QR_CODE"))
        assertEquals(TwistAddress.EXAMPLE_ADDRESS, scannedAddress(result.contents!!))
    }
}

