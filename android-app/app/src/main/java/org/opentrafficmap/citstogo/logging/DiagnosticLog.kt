package org.opentrafficmap.citstogo.logging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.Instant
import java.util.logging.Formatter
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

enum class LogSeverity { DEBUG, INFO, WARNING, ERROR }

data class DiagnosticEntry(
    val id: Long,
    val timestamp: Instant,
    val severity: LogSeverity,
    val source: String,
    val message: String,
    val thread: String = "",
) {
    fun asText(): String =
        "$timestamp ${severity.name} [$source] ${if (thread.isEmpty()) "" else "($thread) "}$message"
}

/**
 * Thread-safe, bounded history of this process, optionally mirrored to a [sink] that outlives it. Does not
 * retain Throwable or Android objects.
 *
 * Polling loops repeat the same few messages, which would push everything else out of the history. A message
 * equal to one of the last [REPEAT_WINDOW] kept ones is only counted; the count is reported when something new
 * arrives, on [flush], and every [REPEAT_REPORT_MS] while the loop goes on.
 */
class DiagnosticLog(private val capacity: Int = 2_000) : Handler() {
    init {
        require(capacity > 0)
        level = Level.ALL
    }

    private data class Key(val severity: LogSeverity, val source: String, val message: String)

    private var nextId = 0L
    private val mutableEntries = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    val entries = mutableEntries.asStateFlow()
    private val recent = ArrayDeque<Key>(REPEAT_WINDOW)
    private var repeats = 0L
    private var repeatsSince = 0L
    private var lastRepeat = 0L
    /** Receives every entry, in order. Called under this handler's lock, so it must not block or log. */
    var sink: ((DiagnosticEntry) -> Unit)? = null
        @Synchronized set
    private val messageFormatter = object : Formatter() {
        override fun format(record: LogRecord): String = formatMessage(record)
    }

    @Synchronized
    override fun publish(record: LogRecord) {
        if (!isLoggable(record)) return
        val severity = when {
            record.level.intValue() >= Level.SEVERE.intValue() -> LogSeverity.ERROR
            record.level.intValue() >= Level.WARNING.intValue() -> LogSeverity.WARNING
            record.level.intValue() >= Level.INFO.intValue() -> LogSeverity.INFO
            else -> LogSeverity.DEBUG
        }
        val message = buildString {
            append(messageFormatter.formatMessage(record).orEmpty().take(8_192))
            record.thrown?.let { append('\n'); append(it.stackTraceToString().take(8_192)) }
        }
        val key = Key(severity, (record.loggerName ?: "Java").take(256), message)
        if (key in recent) {
            if (repeats++ == 0L) repeatsSince = record.millis
            lastRepeat = record.millis
            if (record.millis - repeatsSince >= REPEAT_REPORT_MS) reportRepeats()
            return
        }
        reportRepeats()
        if (recent.size == REPEAT_WINDOW) recent.removeFirst()
        recent.addLast(key)
        add(record.millis, severity, key.source, message, Thread.currentThread().name)
    }

    private fun reportRepeats() {
        if (repeats == 0L) return
        val count = repeats
        repeats = 0
        add(lastRepeat, LogSeverity.INFO, "Log", "Preceding messages repeated; $count lines suppressed", "")
    }

    private fun add(millis: Long, severity: LogSeverity, source: String, message: String, thread: String) {
        val entry = DiagnosticEntry(nextId++, Instant.ofEpochMilli(millis), severity, source, message, thread)
        mutableEntries.value = (mutableEntries.value.takeLast(capacity - 1) + entry)
        sink?.invoke(entry)
    }

    @Synchronized
    fun clear() {
        mutableEntries.value = emptyList()
        recent.clear()
        repeats = 0
    }

    @Synchronized
    override fun flush() = reportRepeats()
    override fun close() = Unit

    private companion object {
        const val REPEAT_WINDOW = 4
        const val REPEAT_REPORT_MS = 60_000L
    }
}

object AppLogging {
    val history = DiagnosticLog()
    // Keep a strong reference: JUL's registry can hold loggers weakly.
    private val appLogger = Logger.getLogger("org.opentrafficmap.citstogo")

    /** The persisted history, once [persist] was called. */
    @Volatile var files: RotatingFileLog? = null
        private set

    @Synchronized
    fun install() {
        val root = Logger.getLogger("")
        if (root.handlers.none { it === history }) root.addHandler(history)
        // App debug records propagate to the handler without enabling verbose third-party logs.
        appLogger.level = Level.ALL
    }

    /** Mirrors the history into [directory] and records uncaught exceptions before the process dies. */
    @Synchronized
    fun persist(directory: File, header: () -> String) {
        if (files != null) return
        val log = RotatingFileLog(directory, header)
        files = log
        history.sink = { log.append(it.asText()) }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                appLogger.log(Level.SEVERE, "Uncaught exception on thread ${thread.name}", error)
                flush()
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun flush() {
        history.flush()
        files?.flush()
    }

    fun clear() {
        history.clear()
        files?.clear()
    }
}

/**
 * Writes the plain-text report the Logs page exports: the [persisted] history of all stored sessions, or this
 * process's [entries] when there is none.
 */
fun writeDiagnosticReport(
    out: Appendable,
    entries: List<DiagnosticEntry>,
    appVersion: String,
    platform: String,
    persisted: String? = null,
    usbDevices: List<String>? = null,
) {
    out.appendLine("C-ITS to go $appVersion; diagnostic log (UTC)")
    out.appendLine(platform)
    usbDevices?.let { devices ->
        out.appendLine("USB devices at export: ${devices.size}")
        devices.forEach { out.appendLine("  $it") }
    }
    if (persisted.isNullOrBlank()) entries.forEach { out.appendLine(it.asText()) }
    else out.append(persisted)
}
