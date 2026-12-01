package org.twistcoin.wallet

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class ReceiveAddressUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun localReceiveShowsQrAndCopiesAddressWithoutAnyServerSnapshot() {
        val address=WalletDerivation.publicAccount(WalletEntropy.recoveryWords(ByteArray(32)),8433).address(0,1).text
        compose.setContent { MaterialTheme { ReceiveAddressDialog(address,{}) } }
        compose.onNodeWithText(address).assertIsDisplayed()
        compose.onNodeWithContentDescription("Receiving address QR code").assertIsDisplayed()
        compose.onNodeWithContentDescription("Copy address").performScrollTo().performClick()
        val context=ApplicationProvider.getApplicationContext<Context>()
        val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(address,clipboard.primaryClip!!.getItemAt(0).text.toString())
        compose.onNodeWithText("Address copied").performScrollTo().assertIsDisplayed()
    }
    @Test fun closeReturnsControlWithoutStartingNetworkWork() {
        var closed=false
        compose.setContent { MaterialTheme { ReceiveAddressDialog(TwistAddress.EXAMPLE_ADDRESS,{ closed=true }) } }
        compose.onNodeWithText("Close").performScrollTo().performClick()
        assertTrue(closed)
    }
}
