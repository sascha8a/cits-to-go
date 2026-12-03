package org.opentrafficmap.citstogo.logging

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

class DiagnosticLogTest {
    @Test fun `JUL handler captures severity formatted parameters and exception causes`() {
        val log = DiagnosticLog()
        val logger = Logger.getAnonymousLogger().apply {
            useParentHandlers = false
            level = Level.ALL
            addHandler(log)
        }
        logger.fine("setup")
        logger.log(Level.INFO, "MTU {0}", 517)
        logger.warning("timeout")
        logger.log(Level.SEVERE, "connect failed", IllegalStateException("outer", IllegalArgumentException("inner")))
        val entries = log.entries.value
        assertEquals(LogSeverity.entries, entries.map { it.severity })
        assertEquals("MTU 517", entries[1].message)
        assertTrue(entries.last().message.contains("Caused by: java.lang.IllegalArgumentException: inner"))
        assertTrue(entries.last().asText().contains("ERROR"))
    }

    @Test fun `history evicts oldest and clear never reuses entry IDs`() {
        val log = DiagnosticLog(2)
        repeat(3) { log.publish(LogRecord(Level.INFO, "message $it")) }
        assertEquals(listOf("message 1", "message 2"), log.entries.value.map { it.message })
        val lastId = log.entries.value.last().id
        log.clear()
        assertTrue(log.entries.value.isEmpty())
        log.publish(LogRecord(Level.INFO, "new"))
        assertTrue(log.entries.value.single().id > lastId)
    }

    @Test fun `concurrent callbacks preserve all entries and unique ordered IDs`() {
        val log = DiagnosticLog(1_000)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks = (0 until 400).map { index ->
                executor.submit { log.publish(LogRecord(Level.INFO, "callback $index")) }
            }
            tasks.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(400, log.entries.value.size)
            assertEquals((0L until 400L).toList(), log.entries.value.map { it.id })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun `oversized messages and handler threshold are bounded`() {
        val log = DiagnosticLog()
        log.level = Level.WARNING
        log.publish(LogRecord(Level.INFO, "ignored"))
        log.publish(LogRecord(Level.WARNING, "x".repeat(100_000)))
        assertEquals(8_192, log.entries.value.single().message.length)
    }

    @Test fun `installation is idempotent and captures child logger debug messages`() {
        AppLogging.install()
        AppLogging.install()
        AppLogging.history.clear()
        Logger.getLogger("org.opentrafficmap.citstogo.Test").fine("debug callback")
        assertEquals(1, AppLogging.history.entries.value.count { it.message == "debug callback" })
    }

    @Test fun `report starts with the version and platform lines then one line per entry`() {
        val entries = listOf(
            DiagnosticEntry(1, java.time.Instant.parse("2026-01-02T03:04:05Z"), LogSeverity.INFO, "a", "first"),
            DiagnosticEntry(2, java.time.Instant.parse("2026-01-02T03:04:06Z"), LogSeverity.ERROR, "b", "second"),
        )
        val report = StringBuilder().also { writeDiagnosticReport(it, entries, "1.2.3", "Android 15 API 35; Test Device") }

        assertEquals(
            listOf(
                "C-ITS to go 1.2.3; diagnostic log (UTC)",
                "Android 15 API 35; Test Device",
                "2026-01-02T03:04:05Z INFO [a] first",
                "2026-01-02T03:04:06Z ERROR [b] second",
            ),
            report.lines().dropLast(1),
        )
    }

    private fun record(message: String, millis: Long = 0) =
        LogRecord(Level.INFO, message).apply { this.millis = millis }

    @Test fun `a polling cycle is kept once and its repeats are counted`() {
        val log = DiagnosticLog()
        val sunk = mutableListOf<String>()
        log.sink = { sunk += it.message }
        repeat(5) {
            log.publish(record("waiting"))
            log.publish(record("reconnect in 2000 ms"))
        }
        log.publish(record("connected"))
        val expected = listOf(
            "waiting", "reconnect in 2000 ms", "Preceding messages repeated; 8 lines suppressed", "connected",
        )
        assertEquals(expected, log.entries.value.map { it.message })
        assertEquals(expected, sunk)
    }

    @Test fun `a loop that never ends is still reported`() {
        val log = DiagnosticLog()
        (0L..70L).forEach { log.publish(record("waiting", it * 1_000)) }
        assertEquals(
            listOf("waiting", "Preceding messages repeated; 61 lines suppressed"),
            log.entries.value.map { it.message },
        )
        log.flush()
        assertEquals("Preceding messages repeated; 9 lines suppressed", log.entries.value.last().message)
    }

    @Test fun `entries name the logging thread`() {
        val log = DiagnosticLog()
        log.publish(record("hello"))
        val entry = log.entries.value.single()
        assertEquals(Thread.currentThread().name, entry.thread)
        assertTrue(entry.asText().endsWith("(${entry.thread}) hello"))
    }

    @Test fun `report prefers the persisted history and lists USB devices`() {
        val entries = listOf(DiagnosticEntry(1, java.time.Instant.EPOCH, LogSeverity.INFO, "a", "memory only"))
        val report = StringBuilder().also {
            writeDiagnosticReport(it, entries, "1", "platform", persisted = "old session\nthis session\n", usbDevices = listOf("esp"))
        }.toString()
        assertEquals(
            listOf("C-ITS to go 1; diagnostic log (UTC)", "platform", "USB devices at export: 1", "  esp", "old session", "this session"),
            report.lines().dropLast(1),
        )
    }
}
