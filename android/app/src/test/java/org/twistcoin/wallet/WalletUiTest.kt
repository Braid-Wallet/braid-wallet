package org.twistcoin.wallet

import android.app.Application
import android.app.Activity
import android.content.Intent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.runtime.CompositionLocalProvider
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.net.UnknownHostException
import org.bitcoinj.core.Base58

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26,35], qualifiers = "w411dp-h891dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WalletUiTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var app: Application
    private lateinit var model: WalletViewModel
    private var screenModel by mutableStateOf<WalletViewModel?>(null)
    private val store = ViewModelStore()
    @Volatile private var offline = false
    @Volatile private var malformed = false
    private var largeText by mutableStateOf(false)
    private var renderedView: android.view.View?=null
    private var deniedCamera = false
    private var scanContents: String? = null
    private val scannerOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                val value = scanContents
                dispatchResult(requestCode, if (value == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                    if (deniedCamera) Intent().putExtra(com.google.zxing.client.android.Intents.Scan.MISSING_CAMERA_PERMISSION,true) else value?.let { Intent().putExtra("SCAN_RESULT", it).putExtra("SCAN_RESULT_FORMAT", "QR_CODE") })
            }
        }
    }
    private fun transaction() = JSONObject(javaClass.getResourceAsStream("/mining-reward.json")!!.bufferedReader().use { it.readText() })
    private fun repository() = ExplorerRepository { path ->
        if (offline) throw UnknownHostException("test")
        if (malformed) throw org.json.JSONException("internal response field missing")
        when {
            path == "/api/block/0" -> JSONObject().put("hash",ExplorerRepository.GENESIS)
            path == "/api/blocks/tip" -> JSONObject().put("height",100)
            path.startsWith("/api/address/") -> {
                val address = TwistAddress.parse(path.substringAfter("/api/address/").substringBefore('?'))
                val isMining = address.text == TwistAddress.EXAMPLE_ADDRESS
                val id = transaction().getString("txid")
                JSONObject().put("validateaddress",JSONObject().put("isvalid",true).put("scriptPubKey",address.scriptHex))
                    .put("electrumScripthash",address.electrumHash)
                    .put("txHistory",JSONObject().put("balanceSat",if (isMining) 20_00000000L else 0)
                        .put("txCount",if (isMining) 1 else 0).put("txids",if (isMining) JSONArray().put(id) else JSONArray())
                        .put("blockHeightsByTxid",if (isMining) JSONObject().put(id,90) else JSONObject()))
            }
            else -> transaction()
        }
    }
    @Before fun start() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("watch-only",Context.MODE_PRIVATE).edit().clear().commit()
        model = WalletViewModel(app,repository())
        screenModel = model
        store.put("wallet",model)
        compose.setContent { renderedView=androidx.compose.ui.platform.LocalView.current; CompositionLocalProvider(LocalActivityResultRegistryOwner provides scannerOwner) { TwistTheme { val density = androidx.compose.ui.platform.LocalDensity.current; CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, if (largeText) 2f else 1f)) { WalletScreen(screenModel!!,showToolsInitially=true) } } } }
        await { !model.state.value.busy && model.state.value.snapshot != null }
    }
    @After fun stop() { store.clear() }
    private fun await(condition: () -> Boolean) {
        compose.waitUntil(10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            condition()
        }
    }

    @Test
    @Config(sdk = [26,35], qualifiers = "w320dp-h640dp")
    fun largeTextOnSmallScreenKeepsActionsReachable() {
        compose.runOnIdle { largeText = true }
        compose.onNodeWithText("Show QR").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Copy address").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Close").performScrollTo().performClick()
        compose.onNodeWithText("Saved addresses (0)").performScrollTo().performClick()
        compose.onNodeWithText("Close").assertIsDisplayed().performClick()
        compose.onNodeWithTag("wallet-content").performScrollToNode(hasTestTag("transaction-row"))
        compose.onNodeWithTag("transaction-row").performClick()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        compose.onNodeWithTag("tx-detail").assertDoesNotExist()
    }
    @Test fun deniedCameraLeavesWalletUsable() {
        deniedCamera = true
        compose.onNodeWithText("Scan address QR").performClick()
        compose.onNodeWithText("Camera permission was not granted. You can still paste or type a public address.").assertExists()
        compose.onNode(hasSetTextAction() and hasText("Public address (TWIST, BTC or BCH)")).assertTextContains(TwistAddress.EXAMPLE_ADDRESS)
        compose.onNodeWithText("Refresh").assertIsEnabled()
        compose.onNodeWithText("Show QR").assertIsEnabled()
    }
    @Test fun scanningDoesNotLoadOrReplaceAddressOnInvalidOrCancelledResult() {
        val field = compose.onNode(hasSetTextAction() and hasText("Public address (TWIST, BTC or BCH)"))
        val second = Base58.encodeChecked(65,ByteArray(20))
        scanContents = second
        compose.onNodeWithText("Scan address QR").performClick()
        field.assertTextContains(second)
        compose.onNodeWithText("Address scanned. Tap Refresh to look it up.").assertExists()
        Assert.assertEquals(TwistAddress.EXAMPLE_ADDRESS, model.state.value.snapshot!!.address.text)
        compose.onNodeWithText("Show QR").assertIsNotEnabled()
        scanContents = "not a public address"
        compose.onNodeWithText("Scan address QR").performClick()
        field.assertTextContains(second)
        compose.onNodeWithText("This QR code is not a TwistCoin, Bitcoin or Bitcoin Cash address.").assertExists()
        scanContents = null
        compose.onNodeWithText("Scan address QR").performClick()
        field.assertTextContains(second)
        compose.onNodeWithText("Refresh").performClick()
        await { !model.state.value.busy && model.state.value.snapshot?.address?.text == second }
        compose.onNodeWithText("Show QR").assertIsEnabled()
    }
    @Test fun receiveCopiesFullAddressAndEditingDisablesReceive() {
        compose.onNodeWithText("20 TWIST").assertExists()
        compose.onNodeWithText("Show QR").performClick()
        compose.onNodeWithContentDescription("Receiving address QR code").assertExists()
        compose.onNodeWithContentDescription("Copy address").performScrollTo().performClick()
        compose.onNodeWithText("Address copied").assertExists()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        Assert.assertEquals(TwistAddress.EXAMPLE_ADDRESS,clipboard.primaryClip!!.getItemAt(0).text.toString())
        compose.onNodeWithText("Close").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Public address (TWIST, BTC or BCH)")).performTextReplacement("invalid")
        compose.onNodeWithText("Show QR").assertIsNotEnabled()
    }
    @Test fun malformedRefreshPreservesBalanceAndRecovers() {
        malformed = true
        compose.onNodeWithText("Refresh").performClick()
        await { !model.state.value.busy && model.state.value.error != null }
        compose.onNodeWithText("The explorer returned incomplete or unreadable data.", substring = true).assertExists()
        compose.onNodeWithText("20 TWIST").assertExists()
        malformed = false
        compose.onNodeWithText("Refresh").performClick()
        await { !model.state.value.busy && model.state.value.error == null }
        compose.onNodeWithText("Confirmed balance").assertExists()
    }
    @Test fun offlineRefreshRetainsDataAndRecovers() {
        offline = true
        compose.onNodeWithText("Refresh").performClick()
        await { !model.state.value.busy && model.state.value.error != null }
        compose.onNodeWithText("Could not connect to the explorer",substring = true).assertExists()
        compose.onNodeWithText("20 TWIST").assertExists()
        offline = false
        compose.onNodeWithText("Refresh").performClick()
        await { !model.state.value.busy && model.state.value.error == null }
        compose.onNodeWithText("Confirmed balance").assertExists()
    }
    @Test fun transactionDetailsOpenInsideWalletAndCopyId() {
        compose.onNodeWithTag("wallet-content").performScrollToNode(hasTestTag("transaction-row"))
        compose.onNodeWithTag("transaction-row").performClick()
        compose.onNodeWithTag("tx-detail").assertExists()
        compose.onNodeWithText("Personal memo").assertExists()
        compose.onNodeWithText("Show").performScrollTo().performClick()
        try {
            await { compose.onAllNodesWithText("Outputs to this address: 20 TWIST").fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes().indices.joinToString("\n") { compose.onAllNodes(isRoot())[it].printToString() }
            throw AssertionError(roots,e)
        }
        compose.onNodeWithText("Copy transaction ID").performScrollTo().performClick()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        Assert.assertEquals(transaction().getString("txid"),clipboard.primaryClip!!.getItemAt(0).text.toString())
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithTag("tx-detail").assertDoesNotExist()
    }
    @Test fun namedAddressCanBeSavedAndRemovedThroughScreen() {
        compose.runOnIdle { model.saveAddress(TwistAddress.EXAMPLE_ADDRESS,"Mining") }
        compose.onNodeWithText("Saved addresses (1)").performClick()
        compose.onNodeWithText("Save address").performClick()
        compose.onNode(hasSetTextAction() and hasText("Address name")).assertTextContains("Mining")
        compose.onNode(hasText("Mining") and isSelected()).assertExists()
        Assert.assertEquals("Mining",model.savedAddresses.value.single().name)
        compose.onNodeWithText("Remove").performScrollTo().performClick()
        Assert.assertTrue(model.savedAddresses.value.isEmpty())
    }
    @Test fun reopeningOfflineRestoresOriginalSnapshot() {
        val originalTime = model.state.value.snapshot!!.refreshedAt
        offline = true
        compose.runOnIdle {
            store.clear()
            model = WalletViewModel(app,repository())
            store.put("wallet",model)
            screenModel = model
        }
        await { !model.state.value.busy && model.state.value.error != null }
        compose.onNodeWithTag("wallet-content").performScrollToNode(hasText("Saved confirmed balance"))
        compose.onNodeWithText("Saved confirmed balance").assertExists()
        compose.onNodeWithText("20 TWIST").assertExists()
        Assert.assertEquals(originalTime,model.state.value.snapshot!!.refreshedAt)
    }
    @Test fun offlineAddressSwitchDoesNotCarryAnotherBalance() {
        val second = Base58.encodeChecked(65,ByteArray(20))
        compose.runOnIdle {
            model.saveAddress(TwistAddress.EXAMPLE_ADDRESS,"Mining")
            model.saveAddress(second,"Second")
            model.refresh(second)
        }
        await { !model.state.value.busy && model.state.value.snapshot?.address?.text == second }
        Assert.assertEquals(0L,model.state.value.snapshot!!.confirmedWisps)
        offline = true
        compose.onNodeWithText("Saved addresses (2)").performClick()
        compose.onAllNodesWithText("Load address")[0].performScrollTo().performClick()
        await { !model.state.value.busy && model.state.value.error != null }
        compose.onNodeWithTag("wallet-content").performScrollToNode(hasText("Saved confirmed balance"))
        compose.onNodeWithText("Saved confirmed balance").assertExists()
        compose.onNodeWithText("20 TWIST").assertExists()
        Assert.assertEquals(TwistAddress.EXAMPLE_ADDRESS,model.state.value.snapshot!!.address.text)
        Assert.assertEquals(TwistAddress.EXAMPLE_ADDRESS,app.getSharedPreferences("watch-only",Context.MODE_PRIVATE).getString("address",null))
    }
    @Test fun homeSendAndReceiveOpenOwnedWalletSelection() {
        compose.onNodeWithText("Wallet",useUnmergedTree=true).performClick()
        compose.onNodeWithText("Send").performClick()
        compose.onNodeWithText("Choose the wallet to send from").assertExists()
        compose.onNodeWithText("Close").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Receive").performClick()
        compose.onNodeWithText("Choose the wallet to receive into").assertExists()
    }
    @Test fun watchedFundsAreSeparatedFromWalletTotal() {
        compose.onNodeWithText("20 TWIST").assertExists()   // detail page: one balance
        compose.onNodeWithText("Wallet",useUnmergedTree=true).performClick()
        compose.onNodeWithText("Total wallet balance").assertExists()
        compose.onNodeWithText("0").assertExists()
        compose.onNodeWithText("20 TWIST").assertDoesNotExist()
        compose.onNodeWithText("Watch",useUnmergedTree=true).performClick()
        compose.onAllNodesWithText("20 TWIST").assertCountEquals(2)   // card + TwistCoin group total
    }
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.LEGACY)
    fun trackedAddressCanBeScannedWithoutSavingInvalidPrivateData() {
        compose.onNodeWithContentDescription("Back to watched addresses").performClick()
        compose.onNodeWithText("Track an address").performClick()
        scanContents="not a public address"
        compose.onNodeWithText("Scan QR code").performClick()
        compose.onNodeWithText("This QR code is not a TwistCoin, Bitcoin or Bitcoin Cash address.").assertExists()
        Assert.assertTrue(model.savedAddresses.value.isEmpty())
        scanContents=TwistAddress.EXAMPLE_ADDRESS
        compose.onNodeWithText("Scan QR code").performClick()
        compose.onNode(hasSetTextAction() and hasText("Address to track")).assertTextContains(TwistAddress.EXAMPLE_ADDRESS)
    }
    @Test fun bottomNavigationKeepsSettingsAndWalletActionsReachable() {
        compose.onNodeWithText("Settings",useUnmergedTree=true).performClick()
        compose.onNodeWithText("Backup & security").assertExists()
        compose.onNodeWithText("Wallet",useUnmergedTree=true).performClick()
        compose.onNodeWithText("TwistCoin").assertExists()
        compose.onNodeWithText("YOUR COINS").assertExists()
        compose.onNodeWithText("Watch",useUnmergedTree=true).performClick()
        compose.onNodeWithText("Track an address").assertExists()
        compose.onNodeWithText("Send TWIST").assertDoesNotExist()
    }
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun renderHomeWithToolsCollapsed() {
        compose.onNodeWithText("Hide address tools").performClick()
        compose.onNodeWithText("Watch only · not part of your wallet").assertExists()
        compose.onNodeWithText("Public address (TWIST, BTC or BCH)").assertDoesNotExist()
        val directory=System.getenv("TWIST_DESIGN_RENDER") ?: return
        compose.runOnIdle {
            val view=renderedView!!.rootView
            val bitmap=android.graphics.Bitmap.createBitmap(view.width,view.height,android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val file=java.io.File(directory,"watch.png"); file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        }
    }
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun watchListShowsEachTrackedAddressWithBalanceAndOpensDetail() {
        compose.runOnIdle { model.saveAddress(TwistAddress.EXAMPLE_ADDRESS,"Paper wallet") }
        compose.onNodeWithContentDescription("Back to watched addresses").performClick()
        await { model.known.value[TwistAddress.EXAMPLE_ADDRESS] != null }
        compose.onNodeWithText("Paper wallet").assertExists()
        compose.onAllNodesWithText("20 TWIST").assertCountEquals(2)   // card + TwistCoin group total
        System.getenv("TWIST_DESIGN_RENDER")?.let { directory -> compose.runOnIdle {
            val view=renderedView!!.rootView
            val bitmap=android.graphics.Bitmap.createBitmap(view.width,view.height,android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val file=java.io.File(directory,"watch-list.png"); file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        } }
        compose.onNodeWithText("Paper wallet").performClick()
        await { !model.state.value.busy }
        compose.onNodeWithText("Rename or remove").assertExists()
        compose.onNodeWithText("Show QR").assertIsEnabled()
    }
}
