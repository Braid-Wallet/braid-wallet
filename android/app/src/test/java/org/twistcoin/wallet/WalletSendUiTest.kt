package org.twistcoin.wallet
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],qualifiers="w411dp-h891dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WalletSendUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun normalSendAllowsReviewedConfirmationAndRecipientScanning() {
        val address=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        val output=VerifiedOutput(OutputClaim("11".repeat(32),0,10_000,1),false)
        val plan=SpendPlanner.plan(listOf(output),200,5_000,2,22)
        val prepared=PreparedSend(plan,address,address,0,emptyMap(),200,"00".repeat(80),2,SendReview(address,address,plan,1000))
        compose.setContent { MaterialTheme { WalletSendDialog({},broadcastEnabled=true,initialReview=prepared) } }
        compose.onNodeWithText("Unlock and send").assertIsEnabled()
        compose.onNodeWithText("Edit Send").performClick()
        compose.onNodeWithText("Scan QR").assertExists()
    }
    @Test fun showsExactReviewAndKeepsBroadcastDisabledUntilVerification() {
        val address=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        val output=VerifiedOutput(OutputClaim("11".repeat(32),0,10_000,1),false)
        val plan=SpendPlanner.plan(listOf(output),200,5_000,2,22)
        val prepared=PreparedSend(plan,address,address,0,emptyMap(),200,"00".repeat(80),2,SendReview(address,address,plan,1000))
        var closed=false
        compose.setContent { MaterialTheme { WalletSendDialog({ closed=true },initialReview=prepared) } }
        compose.onNodeWithText("Review Send").assertExists()
        compose.onNodeWithText("Amount: 0.00005000 TWIST").assertExists()
        compose.onNodeWithText("Network fee: 0.00000284 TWIST").assertExists()
        compose.onNodeWithText("Total: 0.00005284 TWIST").assertExists()
        compose.onNodeWithText("Unlock and send").assertIsNotEnabled()
        compose.onNodeWithText("Close").performClick()
        assertTrue(closed)
    }
}

