package org.twistcoin.wallet
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class FulcrumSettingsTest {
    @Test fun savesExplicitEndpointAndPreservesItAfterInvalidInput() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("fulcrum-server",Context.MODE_PRIVATE).edit().clear().commit()
        val settings=FulcrumSettings(context)
        assertNull(settings.read())
        val endpoint=FulcrumEndpoint("example.org",50002)
        settings.save(endpoint)
        assertEquals(endpoint,FulcrumSettings(context).read())
        assertThrows(IllegalArgumentException::class.java) { settings.save(FulcrumEndpoint("https://example.org",50002)) }
        assertEquals(endpoint,settings.read())
    }
}
