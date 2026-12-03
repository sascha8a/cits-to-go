package org.opentrafficmap.citstogo.logging

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Log lines kept across processes in a fixed set of size-bounded files. One writer thread owns the files;
 * [append] never blocks the caller, and lines that do not fit the queue are dropped and counted.
 *
 * Nothing here may log: it is the destination of the app's log records.
 */
class RotatingFileLog(
    private val directory: File,
    /** Written at the start of every process and after [clear], so each stretch of the files is attributable. */
    private val header: () -> String,
    private val maxFileBytes: Long = 1L shl 20,
    private val maxFiles: Int = 5,
    queueCapacity: Int = 4_096,
    private val openStream: (File) -> OutputStream = { java.io.FileOutputStream(it, true) },
) {
    private class Task(val run: () -> Unit)

    private val queue = LinkedBlockingQueue<Any>(queueCapacity)
    private val dropped = AtomicLong()
    private var stream: OutputStream? = null
    private var size = 0L
    private val writer: Thread

    init {
        require(maxFileBytes > 0 && maxFiles > 0)
        queue.add(header())
        writer = thread(name = "cits-log-writer", isDaemon = true) { drain() }
    }

    fun append(line: String) {
        if (!queue.offer(line)) dropped.incrementAndGet()
    }

    /** Waits, for at most [timeoutMs], until everything appended so far is handed to the file system. */
    fun flush(timeoutMs: Long = 2_000): Boolean = onWriter(timeoutMs) { stream?.flush() }

    /** All stored lines, oldest first, or null if they cannot be read in time. */
    fun read(timeoutMs: Long = 10_000): String? {
        var text: String? = null
        val completed = onWriter(timeoutMs) {
            stream?.flush()
            text = (maxFiles - 1 downTo 0).map(::file).filter(File::isFile).joinToString("") { it.readText() }
        }
        return text.takeIf { completed }
    }

    fun clear(timeoutMs: Long = 5_000): Boolean = onWriter(timeoutMs) {
        close()
        (0 until maxFiles).forEach { file(it).delete() }
        dropped.set(0)
        write(header())
        stream?.flush()
    }

    /** Runs [block] on the writer thread, after the lines already queued. */
    private fun onWriter(timeoutMs: Long, block: () -> Unit): Boolean {
        // A crash on the writer thread itself must not wait for that thread.
        if (Thread.currentThread() === writer) return false
        val done = CountDownLatch(1)
        var succeeded = false
        val task = Task {
            try {
                block()
                succeeded = true
            } catch (_: IOException) {
                close()
            } finally {
                done.countDown()
            }
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        return try {
            queue.offer(task, timeoutMs, TimeUnit.MILLISECONDS) &&
                done.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) && succeeded
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun drain() {
        while (true) {
            val item = queue.take()
            try {
                if (item is Task) item.run() else write(item as String)
                // Flush when idle: buffered lines would be lost if the process died.
                if (queue.isEmpty()) stream?.flush()
            } catch (_: Exception) {
                dropped.incrementAndGet()
                close()
            }
        }
    }

    private fun write(line: String) {
        val lost = dropped.getAndSet(0)
        try {
            if (lost > 0) writeBytes("($lost log lines dropped)\n".toByteArray())
            writeBytes("$line\n".toByteArray())
        } catch (e: IOException) {
            dropped.addAndGet(lost)
            throw e
        }
    }

    private fun writeBytes(bytes: ByteArray) {
        if (stream == null) open()
        if (size > 0 && size + bytes.size > maxFileBytes) rotate()
        checkNotNull(stream).write(bytes)
        size += bytes.size
    }

    private fun open() {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create log directory")
        val current = file(0)
        size = current.length()
        stream = openStream(current).buffered()
    }

    private fun rotate() {
        close()
        file(maxFiles - 1).delete()
        for (i in maxFiles - 2 downTo 0) file(i).takeIf(File::isFile)?.renameTo(file(i + 1))
        open()
    }

    private fun close() {
        runCatching { stream?.close() }
        stream = null
    }

    private fun file(index: Int) = File(directory, if (index == 0) "diagnostics.log" else "diagnostics.$index.log")
}
