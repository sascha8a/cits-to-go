package org.opentrafficmap.citstogo.gnss

import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Writes lines to a file on its own thread. [record] only queues, so it is safe on a sensor callback thread; when
 * the disk cannot keep up the line is dropped and counted rather than blocking.
 */
internal class PotiRecorder(val file: File, header: String) : Closeable {
    private val queue = LinkedBlockingQueue<String>(QUEUE_CAPACITY)
    private val lines = AtomicLong()
    private val bytes = AtomicLong()
    private val dropped = AtomicLong()

    @Volatile
    private var closing = false
    private val writer = BufferedWriter(OutputStreamWriter(FileOutputStream(file), Charsets.UTF_8))
    private val thread = Thread(::writeLoop, "poti-recorder").apply {
        isDaemon = true
    }

    init {
        write(header)
        thread.start()
    }

    fun record(line: String) {
        if (!closing && !queue.offer(line)) dropped.incrementAndGet()
    }

    fun info() = RecordingInfo(file.name, lines.get(), bytes.get(), dropped.get())

    override fun close() {
        closing = true
        thread.join(JOIN_MS)
    }

    private fun writeLoop() {
        try {
            var flushedAt = System.nanoTime()
            while (true) {
                val line = queue.poll(POLL_MS, TimeUnit.MILLISECONDS)
                if (line != null) write(line)
                val now = System.nanoTime()
                if (now - flushedAt > FLUSH_NANOS) {
                    writer.flush()
                    flushedAt = now
                }
                if (line == null && closing) break
            }
        } catch (e: java.io.IOException) {
            // The disk is full or gone: the recording ends here, which the growing drop count shows.
            queue.clear()
        } finally {
            runCatching { writer.close() }
        }
    }

    private fun write(line: String) {
        writer.write(line)
        writer.newLine()
        lines.incrementAndGet()
        bytes.addAndGet(line.length + 1L)
    }

    private companion object {
        const val QUEUE_CAPACITY = 20_000
        const val POLL_MS = 100L
        const val JOIN_MS = 3_000L
        const val FLUSH_NANOS = 1_000_000_000L
    }
}
