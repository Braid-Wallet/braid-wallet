package org.twistcoin.wallet

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class AppLockGateTest {
    @get:Rule val compose=createComposeRule()
    @Test fun defaultOffAndCancelledUnlockNeverRevealsWallet() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("wallet-options",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        Shadows.shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        var result=Activity.RESULT_CANCELED
        val registry=object: ActivityResultRegistryOwner {
            override val activityResultRegistry=object: ActivityResultRegistry() {
                override fun <I,O> onLaunch(requestCode: Int,contract: ActivityResultContract<I,O>,input: I,options: ActivityOptionsCompat?) { dispatchResult(requestCode,result,null) }
            }
        }
        val lifecycleOwner=object: androidx.lifecycle.LifecycleOwner {
            override val lifecycle=androidx.lifecycle.LifecycleRegistry.createUnsafe(this).apply { currentState=androidx.lifecycle.Lifecycle.State.RESUMED }
        }
        compose.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry, androidx.lifecycle.compose.LocalLifecycleOwner provides lifecycleOwner) { MaterialTheme { AppLockGate { Text("Wallet content") } } } }
        compose.onNodeWithText("Wallet content").assertExists()
        compose.runOnIdle { prefs.edit().putBoolean("app-lock",true).commit() }
        compose.onNodeWithText("Wallet content").assertDoesNotExist()
        compose.onNodeWithText("Unlock wallet").performClick()
        compose.onNodeWithText("Wallet content").assertDoesNotExist()
        result=Activity.RESULT_OK
        compose.onNodeWithText("Unlock wallet").performClick()
        compose.onNodeWithText("Wallet content").assertExists()
        compose.runOnIdle { WalletExternalScreen.begin(); lifecycleOwner.lifecycle.currentState=androidx.lifecycle.Lifecycle.State.CREATED }
        compose.onNodeWithText("Wallet content").assertExists()
        compose.runOnIdle { WalletExternalScreen.finish(); lifecycleOwner.lifecycle.currentState=androidx.lifecycle.Lifecycle.State.RESUMED; lifecycleOwner.lifecycle.currentState=androidx.lifecycle.Lifecycle.State.CREATED }
        compose.onNodeWithText("Wallet content").assertDoesNotExist()
    }
}


