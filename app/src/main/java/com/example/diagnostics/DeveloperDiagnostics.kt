package com.example.diagnostics

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Small bounded developer log. It never writes from the audio callback and deliberately
 * scrubs media URIs and common private storage paths before retaining messages.
 */
object DeveloperDiagnostics {
    private const val MAX_ENTRIES = 600
    private val entries = ArrayDeque<String>()
    private val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private var crashHandlerInstalled = false

    @Synchronized
    fun record(area: String, message: String) {
        val safeMessage = sanitize(message)
        val timestamp = timestampFormat.format(Date())
        entries.addLast(timestamp + " [" + area + "] " + safeMessage)
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }

    fun recordException(area: String, error: Throwable) {
        val stack = error.stackTrace.take(24).joinToString("\n") { "  at " + it }
        record(area, error.javaClass.name + ": " + (error.message ?: "(no message)") + "\n" + stack)
    }

    @Synchronized
    fun exportText(reportHeader: String = ""): String {
        return buildString {
            if (reportHeader.isNotBlank()) {
                appendLine(sanitize(reportHeader))
                appendLine()
            }
            appendLine("Recent events (oldest first; max " + MAX_ENTRIES + " entries)")
            entries.forEach { appendLine(it) }
        }
    }

    @Synchronized
    fun installCrashHandler() {
        if (crashHandlerInstalled) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            recordException("uncaught-" + thread.name, error)
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                thread.threadGroup?.uncaughtException(thread, error) ?: error.printStackTrace()
            }
        }
        crashHandlerInstalled = true
    }

    private fun sanitize(value: String): String {
        return value
            .replace(Regex("""file:///storage/emulated/\d+/[^\s)]+"""), "[storage-path]")
            .replace(Regex("""file:///data/(?:user|user_de)/\d+/[^\s)]+"""), "[app-private-path]")
            .replace(Regex("""/storage/emulated/\d+/[^\s)]+"""), "[storage-path]")
            .replace(Regex("""/data/(?:user|user_de)/\d+/[^\s)]+"""), "[app-private-path]")
            .replace(Regex("""(?:content|file)://[^\s)]+"""), "[media-uri]")
    }
}
