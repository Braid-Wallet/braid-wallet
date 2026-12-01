package org.twistcoin.wallet

import androidx.compose.ui.window.SecureFlagPolicy

/**
 * "Allow screen capture" switch. Off by default; never saved to storage, so protection
 * returns when the app is closed (activity finished or process ended) and reopened.
 * A plain value (not Compose state): it is only read when a protected screen opens.
 */
internal object ScreenCapture {
    @Volatile var allowed: Boolean = false
    val policy: SecureFlagPolicy get() = if(allowed) SecureFlagPolicy.SecureOff else SecureFlagPolicy.SecureOn
}
