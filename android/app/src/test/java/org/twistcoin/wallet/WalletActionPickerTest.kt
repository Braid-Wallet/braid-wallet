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

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],qualifiers="w411dp-h891dp",shadows=[AtomicFileRenameShadow::class])
class WalletActionPickerTest {
    @get:Rule val compose=createComposeRule()
    @Test fun importedOwnedWalletCanBeChosenWithoutUnlockingSecretOrIncludingWatchedAddresses() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val key=javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val vectors=org.json.JSONObject(javaClass.getResource("/import-key-vectors.json")!!.readText()).getJSONArray("vectors")
        val privateKey=ImportedPrivateKey.parse(vectors.getJSONObject(0).getString("wif"))
        val address=privateKey.address(ImportedAddressKind.NATIVE)
        if(ImportedKeyVault(context).entries().none { it.address==address.text }) ImportedKeyVault(context) { key }.import(privateKey,ImportedAddressKind.NATIVE)
        privateKey.close()
        var selected: ImportedKeyEntry?=null
        compose.setContent { MaterialTheme { WalletActionPicker("Send",{ selected=it },{}) } }
        compose.onNodeWithText("Choose the wallet to send from").assertExists()
        // Row 0 is the recovery-word wallet; the imported key follows, shown with its short address.
        compose.onNodeWithText(shortAddress(address.text),substring=true).assertExists()
        compose.onAllNodesWithTag("coin-pick")[1].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(address.text,selected!!.address)
        compose.onNodeWithText(TwistAddress.EXAMPLE_ADDRESS).assertDoesNotExist()
    }
    @Test fun receiveOffersNewAddressOnlyWhenWalletCanDeriveIt() {
        var fresh=false
        compose.setContent { MaterialTheme { ReceiveAddressDialog(TwistAddress.EXAMPLE_ADDRESS,onNewAddress={ fresh=true },onClose={}) } }
        compose.onNodeWithText("New address").performScrollTo().performClick()
        assertTrue(fresh)
    }
    @Test fun receiveOffersPrivateKeyImport() {
        var imported=false
        compose.setContent { MaterialTheme { ReceiveAddressDialog(TwistAddress.EXAMPLE_ADDRESS,onClose={},onImport={ imported=true }) } }
        compose.onNodeWithText("Import a private key").performScrollTo().performClick()
        assertTrue(imported)
    }
    @Test fun keyScreenChosenForOneCoinNamesOnlyThatCoin() {
        compose.setContent { MaterialTheme { SweepKeyScreen(null,only=Chain.BCH) {} } }
        compose.onNodeWithText("Import Bitcoin Cash key").assertExists()
        compose.onNodeWithText("Check a Bitcoin Cash private key",substring=true).assertExists()
        compose.onNodeWithText("Bitcoin or Bitcoin Cash",substring=true).assertDoesNotExist()
    }
    @Test fun importChooserOffersEachCoin() {
        var picked: String?=null
        compose.setContent { MaterialTheme { CoinPickerSheet("Import a private key",question="Which coin is the key for?",onDismiss={},options=listOf(
            CoinPick({},"TwistCoin","Import a key to spend from it",null) { picked="TWIST" },
            CoinPick({},"Bitcoin","Sweep or import a paper wallet",null) { picked="BTC" })) } }
        compose.onNodeWithText("Which coin is the key for?").assertExists()
        // The sheet slides in, so press the option through its click action rather than a screen position.
        compose.onNodeWithContentDescription("Import a private key TwistCoin").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals("TWIST",picked)
    }
}
