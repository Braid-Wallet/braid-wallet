package org.twistcoin.wallet

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.journeyapps.barcodescanner.ScanIntentResult

/** App-owned full-screen authentication/camera must not dispose the awaiting wallet screen. */
internal object WalletExternalScreen {
    @Volatile var pending=false
        private set
    fun begin() { pending=true }
    fun finish() { pending=false }
}
internal class WalletCredentialContract : ActivityResultContract<Intent,androidx.activity.result.ActivityResult>() {
    private val delegate=ActivityResultContracts.StartActivityForResult()
    override fun createIntent(context: Context,input: Intent): Intent {
        val intent=delegate.createIntent(context,input)
        WalletExternalScreen.begin()
        return intent
    }
    override fun parseResult(resultCode: Int,intent: Intent?): androidx.activity.result.ActivityResult {
        WalletExternalScreen.finish()
        return delegate.parseResult(resultCode,intent)
    }
}
internal class WalletScanContract : ActivityResultContract<ScanOptions,ScanIntentResult>() {
    private val delegate=ScanContract()
    override fun createIntent(context: Context,input: ScanOptions): Intent {
        val intent=delegate.createIntent(context,input)
        WalletExternalScreen.begin()
        return intent
    }
    override fun parseResult(resultCode: Int,intent: Intent?): ScanIntentResult {
        WalletExternalScreen.finish()
        return delegate.parseResult(resultCode,intent)
    }
}

internal inline fun walletExternalLaunch(action: ()->Unit) {
    try { action() } catch(error: Exception) { WalletExternalScreen.finish(); throw error }
}
