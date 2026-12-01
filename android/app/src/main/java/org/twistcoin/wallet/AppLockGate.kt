package org.twistcoin.wallet

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable internal fun AppLockGate(content: @Composable ()->Unit) {
    val context=LocalContext.current
    val prefs=remember { context.getSharedPreferences("wallet-options",Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("app-lock",false)) }
    var locked by remember { mutableStateOf(enabled) }
    val owner=androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner,prefs) {
        val observer=androidx.lifecycle.LifecycleEventObserver { _,event -> if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP && enabled && !WalletExternalScreen.pending) locked=true }
        val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,key -> if(key=="app-lock") { enabled=prefs.getBoolean(key,false); locked=enabled } }
        owner.lifecycle.addObserver(observer); prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { owner.lifecycle.removeObserver(observer); prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val unlock=rememberLauncherForActivityResult(WalletCredentialContract()) { if(it.resultCode==Activity.RESULT_OK) locked=false }
    if(!enabled || !locked) content() else Column(Modifier.fillMaxSize().padding(32.dp),verticalArrangement=Arrangement.Center) {
        Text("Braid Wallet",style=MaterialTheme.typography.headlineLarge)
        Text("Unlock to open your wallet",Modifier.padding(vertical=16.dp))
        Button(onClick={
            val manager=context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            @Suppress("DEPRECATION")
            val intent=manager.createConfirmDeviceCredentialIntent("Braid Wallet","Unlock your wallet")
            if(intent!=null) runCatching { unlock.launch(intent) }.onFailure { WalletExternalScreen.finish() }
        }) { Text("Unlock wallet") }
    }
}


