package org.twistcoin.wallet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FiatPreferenceTest {
    @Test fun preferencePersistsAndInvalidStoredCurrencyFallsBack() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("appearance",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        assertEquals("GBP",FiatPreference.read(context))
        FiatPreference.write(context,"EUR")
        assertEquals("EUR",FiatPreference.read(context))
        prefs.edit().putString("fiat-currency","unknown").commit()
        assertEquals("GBP",FiatPreference.read(context))
    }
    @Test(expected=IllegalArgumentException::class) fun unsupportedCurrencyCannotBeSaved() {
        FiatPreference.write(ApplicationProvider.getApplicationContext(),"unknown")
    }
}
