package org.twistcoin.wallet

import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26,35])
class PaymentNotificationsTest {
    @Test fun disabledByDefaultBaselineIsQuietAndNewActivityNotifiesOnce() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("wallet-options",Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("payment-seen",Context.MODE_PRIVATE).edit().clear().commit()
        assertFalse(PaymentNotifications.enabled(app))
        assertFalse(app.getSharedPreferences("wallet-options",Context.MODE_PRIVATE).getBoolean("app-lock",false))
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        PaymentNotifications.configure(app,true)
        assertFalse(app.getSystemService(JobScheduler::class.java).allPendingJobs.isEmpty())
        val manager=Shadows.shadowOf(app.getSystemService(NotificationManager::class.java))
        app.getSystemService(NotificationManager::class.java).cancelAll()
        val owner=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
        fun snapshot(ids: List<String>)=WalletSnapshot(owner,0,0,ids.map { HistoryItem(it,200,false,1) },ids.size.toLong(),200,0,0)
        PaymentNotifications.observe(app,snapshot(listOf("aa".repeat(32))))
        assertEquals(0,manager.size())
        val updated=snapshot(listOf("bb".repeat(32),"aa".repeat(32)))
        PaymentNotifications.observe(app,updated)
        assertEquals(1,manager.size())
        PaymentNotifications.observe(app,updated)
        assertEquals(1,manager.size())
        PaymentNotifications.configure(app,false)
        assertTrue(app.getSystemService(JobScheduler::class.java).allPendingJobs.isEmpty())
    }
}

