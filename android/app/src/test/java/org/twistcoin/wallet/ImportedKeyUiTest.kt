package org.twistcoin.wallet

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class ImportedKeyUiTest {
    @get:Rule val compose=createComposeRule()
    @Before fun clean() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val directory=File(context.noBackupFilesDir,"imported-wallets")
        check(directory.canonicalFile.parentFile==context.noBackupFilesDir.canonicalFile)
        directory.deleteRecursively()
    }
    @Test fun previewShowsLoadedBalanceWithoutFormatLabelsOrBackupCheckbox() {
        val key=ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=2 },true)
        val address=key.address(ImportedAddressKind.NATIVE).text
        val wif=key.exportWif(); key.close()
        compose.setContent { MaterialTheme { ImportedKeyDialog({ _,_->null },{}, {},balanceLoader={ AccountOverview(200,123000000,0,0,0,123000000,emptyList()) }) } }
        compose.onNode(hasSetTextAction() and hasText("Private key (WIF)")).performTextInput(wif)
        compose.onNodeWithText("Check key and show addresses").performScrollTo().performClick()
        compose.onNodeWithText(address).performScrollTo().assertExists()
        compose.onNodeWithText("Balance: 1.23000000 TWIST").assertExists()
        compose.onNodeWithText("Native SegWit").assertDoesNotExist()
        compose.onNodeWithText("Legacy").assertDoesNotExist()
        compose.onNode(isToggleable()).assertDoesNotExist()
        compose.onNodeWithText("Unlock phone and import").performScrollTo().assertIsEnabled()
        assertTrue(ImportedKeyVault(ApplicationProvider.getApplicationContext()).entries().isEmpty())
    }
    @Test fun invalidKeyRemainsOnImportFormAndCancelPreviewDoesNotStoreIt() {
        compose.setContent { MaterialTheme { ImportedKeyDialog({ _,_->null },{}, {},balanceLoader={ AccountOverview(200,123000000,0,0,0,123000000,emptyList()) }) } }
        val field=compose.onNode(hasSetTextAction() and hasText("Private key (WIF)"))
        field.performTextInput("invalid")
        compose.onNodeWithText("Check key and show addresses").performScrollTo().performClick()
        compose.onNodeWithText("Invalid TwistCoin mainnet WIF private key. Check its complete text, network and checksum.").assertExists()
        val key=ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=2 },false)
        field.performScrollTo().performTextReplacement(key.exportWif()); key.close()
        compose.onNodeWithText("Check key and show addresses").performScrollTo().performClick()
        compose.onNodeWithText("Native SegWit").assertDoesNotExist()
        compose.onNodeWithText("Cancel key preview").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Private key (WIF)")).assertTextEquals("Private key (WIF)","")
        assertTrue(ImportedKeyVault(ApplicationProvider.getApplicationContext()).entries().isEmpty())
    }
    @Test fun failedBalanceIsNotPresentedAsZeroAndFundedLegacyAddressIsSelectedAutomatically() {
        val key=ImportedPrivateKey.fromBytes(ByteArray(32).apply { this[31]=2 },true)
        val legacy=key.address(ImportedAddressKind.LEGACY).text
        val wif=key.exportWif(); key.close()
        compose.setContent { MaterialTheme { ImportedKeyDialog({ _,_->null },{}, {},balanceLoader={ address ->
            if(address.text!=legacy) error("Offline")
            AccountOverview(200,200000000,0,0,0,200000000,emptyList())
        }) } }
        compose.onNode(hasSetTextAction() and hasText("Private key (WIF)")).performTextInput(wif)
        compose.onNodeWithText("Check key and show addresses").performScrollTo().performClick()
        compose.onNodeWithText(legacy).assertExists()
        compose.onNodeWithText("Balance: 2.00000000 TWIST").assertExists()
        compose.onNodeWithText("Other address").performClick()
        compose.onNodeWithText("Balance unavailable").assertExists()
        compose.onNodeWithText("Balance: 0.00000000 TWIST").assertDoesNotExist()
    }
}


