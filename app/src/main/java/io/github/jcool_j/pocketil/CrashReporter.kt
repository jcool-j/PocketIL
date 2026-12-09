package io.github.jcool_j.pocketil

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import java.util.Date

/**
 * Last-resort crash capture: writes the stack trace of the next uncaught
 * exception to a private file, then hands off to the previous handler (the
 * crash still happens normally). Settings offers a "share crash log" row
 * when a trace exists, so the next field crash comes back to us as a real
 * stack trace instead of a guess.
 */
class CrashReporter(context: Context) : Thread.UncaughtExceptionHandler {

    private val appContext = context.applicationContext
    private val previous = Thread.getDefaultUncaughtExceptionHandler()
    private val logFile = File(appContext.filesDir, "last_crash.txt")

    val hasLog: Boolean get() = logFile.exists() && logFile.length() > 0

    fun install() = Thread.setDefaultUncaughtExceptionHandler(this)

    companion object {
        @Volatile private var shared: CrashReporter? = null

        /** Install the process-wide reporter; returns it for the settings row. */
        fun install(context: Context): CrashReporter =
            CrashReporter(context.applicationContext).also {
                it.install()
                shared = it
            }

        /**
         * Record a CAUGHT error. Silent catches keep the app alive but hide
         * bugs; logging them into the same file means the settings
         * "share crash log" row also captures non-fatal failures.
         */
        fun logNonFatal(source: String, error: Throwable) =
            shared?.appendNonFatal(source, error)
    }

    private fun appendNonFatal(source: String, error: Throwable) {
        try {
            logFile.appendText(
                "\n--- non-fatal: $source @ ${Date()} ---\n${Log.getStackTraceString(error)}")
        } catch (_: Exception) {}
    }

    override fun uncaughtException(thread: Thread, error: Throwable) {
        try {
            logFile.appendText(
                "\n--- FATAL @ ${Date()} (${thread.name}) ---\n${Log.getStackTraceString(error)}")
        } catch (_: Exception) {}
        previous?.uncaughtException(thread, error) ?: kotlin.system.exitProcess(2)
    }

    /** The saved trace, or null when there is none (or it is unreadable). */
    fun logText(): String? = try {
        logFile.takeIf { hasLog }?.readText()
    } catch (_: Exception) { null }

    /** Share sheet with the trace as plain text (no FileProvider needed). */
    fun shareIntent(): Intent? = logText()?.let { text ->
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "PocketIL crash log")
            putExtra(Intent.EXTRA_TEXT, text)
        }
    }
}
