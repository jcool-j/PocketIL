package io.github.jcool_j.pocketil

import android.content.Context
import java.io.File

/** Record only app frames, even for local failures. Preserve the system handler. */
class CrashReporter(context: Context) : Thread.UncaughtExceptionHandler {

    private val appContext = context.applicationContext
    private val previous = Thread.getDefaultUncaughtExceptionHandler().let {
        if (it is CrashReporter) it.previousHandler() else it
    }
    private fun previousHandler(): Thread.UncaughtExceptionHandler? = previous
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

        @Suppress("UNUSED_PARAMETER")
        fun logNonFatal(source: String, error: Throwable) = shared?.record(error)
    }

    @Synchronized
    internal fun record(error: Throwable) {
        try {
            val frames = error.stackTrace.asSequence().filter {
                it.className.startsWith("io.github.jcool_j.pocketil.") &&
                    it.className.matches(Regex("[A-Za-z0-9_.$]+")) &&
                    it.methodName.matches(Regex("[A-Za-z0-9_$]+")) &&
                    it.fileName?.matches(Regex("[A-Za-z0-9_]+[.](kt|java)")) == true &&
                    it.lineNumber in 1..999999
            }.take(48).joinToString("\n") { "at ${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }
            if (frames.isNotEmpty()) {
                // Keep bounded local diagnostics and do not retain raw legacy
                // traces once a new failure is recorded.
                logFile.writeText(frames.take(32768))
            }
        } catch (_: Exception) {}
    }

    override fun uncaughtException(thread: Thread, error: Throwable) {
        try { record(error) } finally {
            previous?.uncaughtException(thread, error) ?: kotlin.system.exitProcess(2)
        }
    }

    /** Legacy logs contain arbitrary exception messages, locations and paths.
     * Export only application frame names and source line numbers. */
    internal fun sanitized(): ByteArray {
        val frame = Regex("""^\s*at io\.github\.jcool_j\.pocketil\.([A-Za-z0-9_.$]{1,220})\([A-Za-z0-9_]+\.(?:kt|java):(\d{1,6})\)$""")
        val lines = ArrayDeque<String>()
        java.io.RandomAccessFile(logFile, "r").use { file ->
            file.seek((file.length() - 128 * 1024).coerceAtLeast(0))
            while (true) {
                val match = frame.matchEntire(file.readLine() ?: break) ?: continue
                lines.addLast(match.groupValues[1] + " line " + match.groupValues[2])
                if (lines.size > 48) lines.removeFirst()
            }
        }
        require(lines.isNotEmpty())
        return lines.joinToString("\n", prefix = "PocketIL app frames\n").toByteArray()
    }
}
