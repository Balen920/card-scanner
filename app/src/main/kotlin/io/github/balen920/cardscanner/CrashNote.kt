package io.github.balen920.cardscanner

import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException

/** Writes down what went wrong when the app crashes, so that the settings can show it next time. */
object CrashNote {
    private fun file(context: Context) = File(context.noBackupFilesDir, "last-crash.txt")

    fun install(context: Context) {
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                file(context).writeText(
                    "Card Scanner ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}, " +
                        "${Build.MANUFACTURER} ${Build.MODEL}\n\n${error.stackTraceToString()}",
                )
            } catch (_: IOException) {
                // Nothing more can be done at this point.
            }
            usual?.uncaughtException(thread, error)
        }
    }

    fun read(context: Context): String? = try {
        file(context).takeIf { it.exists() }?.readText()
    } catch (_: IOException) {
        null
    }

    fun clear(context: Context) {
        file(context).delete()
    }
}
