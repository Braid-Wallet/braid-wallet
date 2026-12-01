package org.twistcoin.wallet

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

/** Display preference only. No quote provider is configured until a verified TwistCoin market exists. */
internal object FiatPreference {
    val currencies = listOf("GBP", "USD", "EUR")
    fun read(context: Context): String = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        .getString("fiat-currency", "GBP").takeIf { it in currencies } ?: "GBP"
    fun write(context: Context, currency: String) {
        require(currency in currencies)
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putString("fiat-currency", currency).apply()
    }
}

@Composable internal fun FiatPriceStatus() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("appearance", Context.MODE_PRIVATE) }
    var currency by remember { mutableStateOf(FiatPreference.read(context)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "fiat-currency") currency = FiatPreference.read(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Text("$currency value unavailable · no market price")
}
