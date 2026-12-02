package org.opentrafficmap.citstogo.bridge

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Persists a [MqttSpool]'s read cursor across process deaths. */
interface SpoolOffsets {
    fun load(): Long
    fun save(readOffset: Long)
    /** Persist the reset before replacing the file, so a crash can duplicate but cannot skip records. */
    fun resetBeforeCompaction() = save(0)
}

/**
 * Append-only file spool of payloads waiting for the broker, with a persisted read cursor.
 * The cursor is saved every [PERSIST_EVERY_RECORDS] records; [pending] is recomputed by [recover].
 */
class MqttSpool(
    private val file: File,
    private val offsets: SpoolOffsets,
    private val maxRecords: Long = MAX_RECORDS,
    private val maxBytes: Long = MAX_BYTES,
) : Closeable {
    data class Record(val payload: ByteArray, val nextOffset: Long)

    private var appendOut: BufferedOutputStream? = null
    private var readOffset = 0L
    private var writeOffset = 0L
    // Keep acknowledgments from batches already on the network valid across file compaction.
    private var fileBase = 0L
    private var pending = 0L
    private var unflushed = 0
    private var capacityDropped = 0L

    init {
        readOffset = offsets.load()
        recover()
    }

    @Synchronized
    fun append(payload: ByteArray) {
        if (payload.isEmpty()) return
        if (payload.size > MAX_PAYLOAD_LEN) throw IOException("MQTT payload too large: ${payload.size}")
        ensureAppendOpen()
        val out = appendOut ?: throw IOException("Spool is closed")
        writeIntLE(out, payload.size)
        out.write(payload)
        writeOffset += 4L + payload.size
        pending += 1
        unflushed += 1
        trimToCapacity()
        // A crash can duplicate up to PERSIST_EVERY_RECORDS publishes, which QoS 0 tolerates.
        if (unflushed >= PERSIST_EVERY_RECORDS) {
            flush()
            persistOffsets()
        }
    }

    @Synchronized
    fun readBatch(maxPackets: Int): List<Record> {
        flush()
        // Fix the bound once; records appended meanwhile belong to the next batch.
        val limit = file.length()
        if (maxPackets <= 0 || readOffset >= limit) return emptyList()
        val records = ArrayList<Record>(maxPackets)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(readOffset)
            var offset = readOffset
            while (records.size < maxPackets && offset + 4 <= limit) {
                val len = readIntLE(raf)
                offset += 4
                if (len <= 0 || len > MAX_PAYLOAD_LEN) throw IOException("Corrupt MQTT spool record length $len")
                if (offset + len > limit) break
                val payload = ByteArray(len)
                raf.readFully(payload)
                offset += len
                records += Record(payload, fileBase + offset)
            }
        }
        return records
    }

    @Synchronized
    fun ack(nextOffset: Long, count: Int) {
        val localOffset = nextOffset - fileBase
        if (count <= 0 || localOffset <= readOffset) return
        val end = localOffset.coerceAtMost(file.length())
        val stillPending = countRecords(readOffset, end)
        readOffset = end
        pending = (pending - stillPending).coerceAtLeast(0L)
        compactIfUseful()
        persistOffsets()
    }

    @Synchronized
    fun pendingCount(): Long = pending.coerceAtLeast(0L)

    /** Packets dropped because the spool was full. */
    @Synchronized
    fun capacityDrops(): Long = capacityDropped

    @Synchronized
    fun clear() {
        closeStream()
        if (file.exists()) file.delete()
        fileBase += writeOffset
        readOffset = 0
        writeOffset = 0
        pending = 0
        unflushed = 0
        persistOffsets()
    }

    @Synchronized
    fun flush() {
        appendOut?.flush()
        unflushed = 0
    }

    @Synchronized
    override fun close() {
        closeStream()
        persistOffsets()
    }

    private fun closeStream() {
        runCatching { appendOut?.flush() }
        runCatching { appendOut?.close() }
        appendOut = null
    }

    private fun ensureAppendOpen() {
        if (appendOut != null) return
        file.parentFile?.mkdirs()
        appendOut = BufferedOutputStream(FileOutputStream(file, true), 64 * 1024)
        writeOffset = file.length()
    }

    private fun recover() {
        if (!file.exists()) {
            readOffset = 0
            writeOffset = 0
            pending = 0
            persistOffsets()
            return
        }
        var len = file.length()
        if (readOffset < 0 || readOffset > len) readOffset = 0
        // Truncate a partially written trailing record.
        val goodEnd = scanGoodEnd(0, len)
        if (goodEnd < len) {
            RandomAccessFile(file, "rw").use { it.setLength(goodEnd) }
            len = goodEnd
        }
        writeOffset = len
        pending = countRecords(readOffset, writeOffset)
        trimToCapacity()
        compactIfUseful()
        persistOffsets()
    }

    /**
     * Drops the oldest records by advancing the cursor until [MAX_RECORDS] / [MAX_BYTES] fit again.
     * This is the only bound on the file during a broker outage.
     */
    private fun trimToCapacity() {
        if (pending <= maxRecords && writeOffset - readOffset <= maxBytes) return
        // The cursor can only skip records that reached the file. [unflushed] counts cursor persists, not bytes.
        appendOut?.flush()
        var dropped = 0L
        RandomAccessFile(file, "r").use { raf ->
            val end = minOf(writeOffset, raf.length())
            while (readOffset + 4 <= end && (pending > maxRecords || end - readOffset > maxBytes)) {
                raf.seek(readOffset)
                val len = readIntLE(raf)
                if (len <= 0 || len > MAX_PAYLOAD_LEN || readOffset + 4L + len > end) break
                readOffset += 4L + len
                pending -= 1
                dropped += 1
            }
        }
        if (dropped > 0) {
            capacityDropped += dropped
            compactIfUseful()
            persistOffsets()
        }
    }

    private fun scanGoodEnd(start: Long, max: Long): Long {
        var offset = start
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            while (offset + 4 <= max) {
                val len = readIntLE(raf)
                if (len <= 0 || len > MAX_PAYLOAD_LEN || offset + 4L + len > max) break
                offset += 4L + len
                raf.seek(offset)
            }
        }
        return offset
    }

    private fun countRecords(start: Long, max: Long): Long {
        var count = 0L
        var offset = start
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            while (offset + 4 <= max) {
                val len = readIntLE(raf)
                if (len <= 0 || len > MAX_PAYLOAD_LEN || offset + 4L + len > max) break
                offset += 4L + len
                raf.seek(offset)
                count += 1
            }
        }
        return count
    }

    private fun compactIfUseful() {
        val len = if (file.exists()) file.length() else 0L
        if (readOffset <= COMPACT_AFTER_BYTES || readOffset <= len / 2) return
        flush()
        closeStream()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileInputStream(file).use { input ->
            FileOutputStream(tmp).use { output ->
                var skipped = 0L
                while (skipped < readOffset) {
                    val n = input.skip(readOffset - skipped)
                    if (n <= 0) throw EOFException("Could not skip spool prefix")
                    skipped += n
                }
                input.copyTo(output, 64 * 1024)
            }
        }
        offsets.resetBeforeCompaction()
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        fileBase += readOffset
        readOffset = 0
        writeOffset = file.length()
        pending = countRecords(0, writeOffset)
    }

    private fun persistOffsets() {
        offsets.save(readOffset)
    }

    companion object {

        const val MAX_PAYLOAD_LEN = 65_535
        private const val COMPACT_AFTER_BYTES = 1024L * 1024L

        /** Records between cursor persists, i.e. the maximum duplicate window after a crash. */
        const val PERSIST_EVERY_RECORDS = 32

        const val MAX_RECORDS = 50_000L
        const val MAX_BYTES = 32L * 1024L * 1024L

        private fun writeIntLE(out: BufferedOutputStream, value: Int) {
            out.write(value and 0xff)
            out.write((value ushr 8) and 0xff)
            out.write((value ushr 16) and 0xff)
            out.write((value ushr 24) and 0xff)
        }

        private fun readIntLE(raf: RandomAccessFile): Int {
            val header = ByteArray(4)
            raf.readFully(header)
            return (header[0].toInt() and 0xff) or
                ((header[1].toInt() and 0xff) shl 8) or
                ((header[2].toInt() and 0xff) shl 16) or
                ((header[3].toInt() and 0xff) shl 24)
        }
    }
}
