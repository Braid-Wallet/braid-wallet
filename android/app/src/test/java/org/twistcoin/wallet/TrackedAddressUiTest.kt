package org.twistcoin.wallet

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class TrackedAddressUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun addSavesAndSelectsNamedMiningAddressWithoutEditingCurrentAddress() {
        var entries=emptyList<WatchedAddress>()
        var selected:String?=null
        compose.setContent { MaterialTheme { AddTrackedAddressDialog(
            { address,name -> entries=WatchList.upsert(entries,address,name); null },
            { selected=it }, {}) } }
        compose.onNodeWithText("Save and view").assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("My mining address")
        compose.onNode(hasSetTextAction() and hasText("Address to track")).performTextInput(TwistAddress.EXAMPLE_ADDRESS)
        compose.onNodeWithText("Save and view").performClick()
        assertEquals(listOf(WatchedAddress(TwistAddress.EXAMPLE_ADDRESS,"My mining address")),entries)
        assertEquals(TwistAddress.EXAMPLE_ADDRESS,selected)
    }

    @Test fun invalidAddressDoesNotChangeSelectionOrCloseDialog() {
        var selected=false
        compose.setContent { MaterialTheme { AddTrackedAddressDialog(
            { address,name -> try { WatchList.upsert(emptyList(),address,name); null } catch(error:Exception) { "Invalid address" } },
            { selected=true }, {}) } }
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Mining")
        compose.onNode(hasSetTextAction() and hasText("Address to track")).performTextInput("incorrect")
        compose.onNodeWithText("Save and view").performClick()
        compose.onNodeWithText("Invalid address").assertExists()
        assertFalse(selected)
    }

    @Test fun savedAddressManagerAllowsAddingDifferentAddressDirectly() {
        val oldAddress=WalletDerivation.publicAccount(WalletEntropy.recoveryWords(ByteArray(32)),8433).address(0,1).text
        var entries=listOf(WatchedAddress(oldAddress,"Old address"))
        var selected:String?=null
        compose.setContent { MaterialTheme { SavedAddressesDialog(entries,oldAddress,
            { address,name -> entries=WatchList.upsert(entries,address,name); null }, {}, { selected=it }, {}) } }
        compose.onNode(hasSetTextAction() and hasText("Address to track")).performScrollTo().performTextReplacement(TwistAddress.EXAMPLE_ADDRESS)
        compose.onNode(hasSetTextAction() and hasText("Address name")).performScrollTo().performTextReplacement("Mining")
        compose.onNodeWithText("Save and view").performScrollTo().performClick()
        assertEquals(2,entries.size)
        assertEquals(TwistAddress.EXAMPLE_ADDRESS,selected)
        assertEquals("Old address",entries.first().name)
    }
}
