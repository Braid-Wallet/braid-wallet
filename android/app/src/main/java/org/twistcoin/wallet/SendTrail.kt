package org.twistcoin.wallet

import android.content.Context

/** Short on-phone record of the steps of recent Send attempts, for diagnosis. Never holds keys, words or amounts. */
internal object SendTrail {
    private const val KEY="lines"
    @Synchronized fun add(context: Context, step: String) {
        val prefs=context.getSharedPreferences("send-trail",Context.MODE_PRIVATE)
        val time=java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.UK).format(java.util.Date())
        val lines=(prefs.getString(KEY,"") ?: "").lines().filter { it.isNotBlank() }+"$time $step"
        prefs.edit().putString(KEY,lines.takeLast(14).joinToString("\n")).apply()
    }
    fun read(context: Context): String = context.getSharedPreferences("send-trail",Context.MODE_PRIVATE).getString(KEY,"") ?: ""
}
