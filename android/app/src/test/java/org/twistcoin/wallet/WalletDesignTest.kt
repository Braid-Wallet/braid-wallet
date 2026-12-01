package org.twistcoin.wallet

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.Rule
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w411dp-h891dp")
class WalletDesignTest {
    @get:Rule val compose=createComposeRule()
    @Test fun settingsThemePersistsAndSupportedActionsAreReachable() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().clear().commit()
        var addresses=false; var backup=false; var imported=false
        var renderedView: android.view.View?=null
        compose.setContent { renderedView=androidx.compose.ui.platform.LocalView.current; TwistTheme { Surface(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),color=MaterialTheme.colorScheme.background) { SettingsScreen({ addresses=true },{ backup=true },{},{ imported=true }) } } }
        compose.onNodeWithText("Display").performClick()
        compose.onNodeWithText("Dark").performClick()
        assertEquals("Dark",context.getSharedPreferences("appearance",Context.MODE_PRIVATE).getString("theme",null))
        compose.onNodeWithText("Display").performClick()
        compose.onNodeWithText("Light").performClick()
        compose.onNodeWithText("Currency").performClick()
        compose.onNodeWithText("EUR").performClick()
        assertEquals("EUR",FiatPreference.read(context))
        compose.onNodeWithText("Address book").performClick(); assertTrue(addresses)
        compose.onNodeWithText("Backup & security").performScrollTo().performClick(); assertTrue(backup)
        compose.onNodeWithText("Import a private key").performScrollTo().performClick(); assertTrue(imported)
        compose.onNodeWithText("TwistCoin private key").assertDoesNotExist()




        assertFalse(context.getSharedPreferences("wallet-options",Context.MODE_PRIVATE).getBoolean("app-lock",false))
    }
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun renderWalletOpeningPage() {
        var view: android.view.View?=null
        compose.setContent { view=androidx.compose.ui.platform.LocalView.current; TwistTheme { Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) { WalletPortfolioScreen({},{},{},{}) } } }
        compose.onNodeWithText("Total wallet balance").assertExists()
        compose.onNodeWithText("Track an address").assertDoesNotExist()
        val directory=System.getenv("TWIST_DESIGN_RENDER") ?: return
        compose.runOnIdle {
            val root=view!!.rootView
            val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bitmap))
            val file=File(directory,"wallet.png"); file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
    }
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun renderBrandedSettings() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().putString("theme","Light").commit()
        var view: android.view.View?=null
        compose.setContent { view=androidx.compose.ui.platform.LocalView.current; TwistTheme { Surface(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),color=MaterialTheme.colorScheme.background) { SettingsScreen({},{},{}) } } }
        val directory=System.getenv("TWIST_DESIGN_RENDER") ?: return
        compose.runOnIdle {
            val root=view!!.rootView
            val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bitmap))
            val file=File(directory,"settings-light.png"); file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
    }
}

