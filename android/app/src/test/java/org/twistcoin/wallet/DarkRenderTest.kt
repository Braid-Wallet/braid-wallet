package org.twistcoin.wallet

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp

/** Dark-theme renders of the main screens, for visual review (written only when TWIST_DESIGN_RENDER is set). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DarkRenderTest {
    @get:Rule val compose=createComposeRule()
    private val context get()=ApplicationProvider.getApplicationContext<Context>()
    @After fun light() { context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().putString("theme","Light").commit() }

    private fun render(name: String, content: @Composable ()->Unit) {
        context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().putString("theme","Dark").commit()
        var view: android.view.View?=null
        compose.setContent { view=androidx.compose.ui.platform.LocalView.current; TwistTheme { Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) { content() } } }
        compose.waitForIdle()
        val directory=System.getenv("TWIST_DESIGN_RENDER") ?: return
        compose.runOnIdle {
            val root=view!!.rootView
            val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bitmap))
            val file=File(directory,name); file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
    }

    @Test fun walletDark() {
        render("wallet-dark.png") { WalletPortfolioScreen({},{},{},{}) }
        compose.onNodeWithText("Total wallet balance").assertExists()
    }
    @Test fun settingsDark() {
        render("settings-dark.png") { androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) { SettingsScreen({},{},{}) } }
        compose.onNodeWithText("Display").assertExists()
    }
    @Test fun sendDark() {
        render("send-dark.png") { WalletSendDialog({},broadcastEnabled=true) }
        compose.onNodeWithText("Paste").assertExists()
    }
    /** The home page coin buttons, raised and (last one) pressed, in light and dark. */
    @Test fun coinButtonsLight()=coinButtons("Light","coin-buttons.png")
    @Test fun coinButtonsDark()=coinButtons("Dark","coin-buttons-dark.png")
    private fun coinButtons(theme: String, name: String) {
        run {
            context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().putString("theme",theme).commit()
            var view: android.view.View?=null
            compose.setContent { view=androidx.compose.ui.platform.LocalView.current; TwistTheme { Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
                androidx.compose.foundation.layout.Column(Modifier.padding(20.dp),verticalArrangement=androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Text("Your coins",style=MaterialTheme.typography.titleMedium)
                    CoinRow({ TwistLogo(40.dp) },"TwistCoin",null,"3,578.99","TWIST",null,TwistCoinColor) {}
                    CoinRow({ CoinIcon(Chain.BTC) },"Bitcoin",null,"0.0012","BTC","£78.00",Chain.BTC.color) {}
                    CoinRow({ CoinIcon(Chain.BCH) },"Bitcoin Cash","Pressed","0.062","BCH","£14.76",Chain.BCH.color,pressedPreview=true) {}
                } } } }
            compose.waitForIdle()
            compose.onNodeWithText("Bitcoin Cash").assertExists()
            val directory=System.getenv("TWIST_DESIGN_RENDER") ?: return
            compose.runOnIdle {
                val root=view!!.rootView
                val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
                root.draw(android.graphics.Canvas(bitmap))
                val file=File(directory,name); file.parentFile!!.mkdirs()
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
        }
    }
    @Test fun bitcoinPageLight() {
        context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().putString("theme","Light").commit()
        val account=ChainAccount.fromWords(Chain.BTC,List(11) { "abandon" }+"about")
        val snapshot=ChainSnapshot(Chain.BTC,1_250_000L,0,listOf(HistoryItem("ab".repeat(32),899990,false,11,1_250_000L,1791200000L,account.address(0,0).text)),
            listOf(ChainAddressRow(0,0,account.address(0,0),1_250_000L)),1,0,900000,System.currentTimeMillis())
        var view: android.view.View?=null
        compose.setContent { view=androidx.compose.ui.platform.LocalView.current; TwistTheme { Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
            CoinPage(Chain.BTC,snapshot,Prices("GBP",mapOf(Chain.BTC to 65000.0,Chain.BCH to 238.0),0),false,null,onBack={},onReceive={},onRefresh={},onShowAddress={}) } } }
        compose.onNodeWithText("Bitcoin").assertExists()
        compose.onNodeWithText("£812.50").assertExists()
        val directory=System.getenv("TWIST_DESIGN_RENDER") ?: return
        compose.runOnIdle {
            val root=view!!.rootView
            val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bitmap))
            val file=File(directory,"bitcoin.png"); file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
    }
}
