package org.twistcoin.wallet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35],qualifiers="w411dp-h891dp")
@LooperMode(LooperMode.Mode.PAUSED)
class LocalWalletUiTest {
    @get:Rule val compose = createComposeRule()
    @Test fun customRecoverySettingsAreRestoredAndCopiedWithoutWords() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        listOf("wallet-v1.vault","wallet-v1.vault.bak","wallet-v1.vault.new").forEach { File(context.noBackupFilesDir,it).delete() }
        compose.setContent { MaterialTheme { LocalWalletDialog({}, {}) } }
        compose.onNodeWithText("Restore existing backup").performScrollTo().performClick()
        compose.onNodeWithText("Restore wallet").assertExists()
        compose.onNode(hasSetTextAction() and hasText("Saved recovery settings (optional)"))
            .performScrollTo().performTextInput(RecoveryDescriptor(12345).encode())
        compose.onNode(hasSetTextAction() and hasText("24 recovery words"))
            .performScrollTo().performTextInput((List(23) { "abandon" }+"art").joinToString(" "))
        compose.onNodeWithText("Validate recovery words").performScrollTo().performClick()
        compose.onNodeWithText("m/84'/12345'/0'",substring=true).performScrollTo().assertExists()
        compose.onNodeWithText("Copy recovery settings").performScrollTo().performClick()
        val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val copied=clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertEquals(12345,RecoveryDescriptor.decode(copied).coinType)
        assertFalse(copied.contains("abandon"))
        assertFalse(WalletVault(context).exists())
    }
    @Test fun foreignRecoverySettingsAreRejectedBeforeCreatingWallet() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        listOf("wallet-v1.vault","wallet-v1.vault.bak","wallet-v1.vault.new").forEach { File(context.noBackupFilesDir,it).delete() }
        compose.setContent { MaterialTheme { LocalWalletDialog({}, {}) } }
        compose.onNodeWithText("Restore existing backup").performScrollTo().performClick()
        val settings=org.json.JSONObject(RecoveryDescriptor(8433).encode()).put("genesis","00".repeat(32)).toString()
        compose.onNode(hasSetTextAction() and hasText("Saved recovery settings (optional)"))
            .performScrollTo().performTextInput(settings)
        compose.onNode(hasSetTextAction() and hasText("24 recovery words"))
            .performScrollTo().performTextInput((List(23) { "abandon" }+"art").joinToString(" "))
        compose.onNodeWithText("Validate recovery words").performScrollTo().performClick()
        compose.onNodeWithText("Recovery settings are invalid or belong to an unsupported wallet format.").assertExists()
        compose.onNodeWithText("24. art").assertDoesNotExist()
        assertFalse(WalletVault(context).exists())
    }
    @Test fun existingWalletDoesNotExposeRecoveryWithoutAuthentication() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf("wallet-v1.vault","wallet-v1.vault.bak","wallet-v1.vault.new").forEach { File(context.noBackupFilesDir,it).delete() }
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        WalletVault(context) { key }.createWallet(ByteArray(32),RecoveryDescriptor(8433))
        compose.setContent { MaterialTheme { LocalWalletDialog({}, {}) } }
        compose.onNodeWithText("Unlock wallet").assertExists()
        compose.onNodeWithText("New receiving address").assertExists()
        compose.onNodeWithText("Scan restored wallet").assertExists()
        compose.onNodeWithText("Server hostname").assertExists()
        compose.onNodeWithText("View recovery backup").assertExists()
        compose.onNodeWithText("24. art").assertDoesNotExist()
        compose.onNodeWithText("Generate recovery words").assertDoesNotExist()
    }
    @Test fun restoreRejectsInvalidWordsThenRequiresBackupBeforeAuthentication() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf("wallet-v1.vault","wallet-v1.vault.bak","wallet-v1.vault.new").forEach { File(context.noBackupFilesDir,it).delete() }
        compose.setContent { MaterialTheme { LocalWalletDialog({}, {}, { ByteArray(32) }) } }
        compose.onNodeWithText("Restore existing backup").performScrollTo().performClick()
        val field = compose.onNode(hasSetTextAction() and hasText("24 recovery words"))
        field.performTextInput("incorrect words")
        compose.onNodeWithText("Validate recovery words").performScrollTo().performClick()
        compose.onNodeWithText("Recovery words are invalid. Check all 24 words and their order.").assertExists()
        field.performScrollTo().performTextReplacement((List(23) { "abandon" } + "art").joinToString(" "))
        compose.onNodeWithText("Validate recovery words").performScrollTo().performClick()
        compose.onNodeWithText("24. art").performScrollTo().assertExists()
        compose.onNodeWithText("Confirm backup and restore").performScrollTo().assertIsNotEnabled()
        assertFalse(WalletVault(context).exists())
    }
    @Test fun creationRequiresBackupAcknowledgementAndCorrectChallengeBeforeUnlock() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf("wallet-v1.vault","wallet-v1.vault.bak","wallet-v1.vault.new").forEach { File(context.noBackupFilesDir,it).delete() }
        var closed = false
        compose.setContent { MaterialTheme { LocalWalletDialog({}, { closed=true }, { ByteArray(32) }) } }
        compose.onNodeWithText("Generate recovery words").performClick()
        compose.onNodeWithText("24. art").performScrollTo().assertExists()
        compose.onNodeWithText("Confirm backup and create").performScrollTo().assertIsNotEnabled()
        compose.onNode(isToggleable()).performScrollTo().performClick()
        compose.onNodeWithText("Confirm backup and create").assertIsNotEnabled()
        (1..24).forEach { position ->
            val matches = compose.onAllNodes(hasSetTextAction() and hasText("Word $position"))
            if(matches.fetchSemanticsNodes().isNotEmpty()) matches[0].performScrollTo().performTextInput(if(position==24) "art" else "abandon")
        }
        compose.onNodeWithText("Confirm backup and create").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Close").performClick()
        assertTrue(closed)
        assertFalse(WalletVault(context).exists())
    }
}

