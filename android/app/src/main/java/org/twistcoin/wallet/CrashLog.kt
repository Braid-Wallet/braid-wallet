package org.twistcoin.wallet

import android.content.Context
import java.io.File

/**
 * If the app ever closes unexpectedly, the technical reason (where in the code it failed) is saved on this phone so it
 * can be copied from Settings > About and sent for fixing. Only the error itself is saved: no keys, words or balances.
 */
internal object CrashLog {
    private fun file(context: Context)=File(context.noBackupFilesDir,"last-crash.txt")
    fun install(context: Context) {
        val app=context.applicationContext
        val previous=Thread.getDefaultUncaughtExceptionHandler()
        if(previous is Recorder) return
        Thread.setDefaultUncaughtExceptionHandler(Recorder(app,previous))
    }
    private class Recorder(val context: Context, val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            runCatching {
                val version=runCatching { context.packageManager.getPackageInfo(context.packageName,0).versionName }.getOrNull()
                val text="Braid Wallet $version\n${DateText.dateTime(System.currentTimeMillis())}\nThread: ${thread.name}\n\n"+android.util.Log.getStackTraceString(error)
                file(context).writeText(text.take(16_000))
            }
            previous?.uncaughtException(thread,error)
        }
    }
    fun read(context: Context): String? = runCatching { file(context).takeIf { it.exists() }?.readText() }.getOrNull()
    fun clear(context: Context) { runCatching { file(context).delete() } }
}
