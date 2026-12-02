package org.opentrafficmap.citstogo.engine

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.station.StationDiscoveryStore

class StationHistoryWriterTest {
    @Test
    fun slowSaveDoesNotBlockClearAndCannotOverwriteTheClearedHistory() = runBlocking {
        val firstMac = "02:00:00:00:00:01"
        val secondMac = "02:00:00:00:00:02"
        val store = StationDiscoveryStore().apply { seedMacAddresses(listOf(firstMac)) }
        val enteredSave = CompletableDeferred<Unit>()
        val allowSave = CountDownLatch(1)
        val writes = mutableListOf<Pair<String, Set<String>>>()
        val writer = StationHistoryWriter(this, save = { json, addresses ->
            if (writes.isEmpty()) {
                enteredSave.complete(Unit)
                check(allowSave.await(5, TimeUnit.SECONDS))
            }
            writes += json to addresses
        }, onFailure = { throw AssertionError(it) })

        writer.submit(store.persistenceSnapshot(), setOf(firstMac))
        try {
            withTimeout(3_000) { enteredSave.await() }
            store.seedMacAddresses(listOf(secondMac))
            writer.submit(store.persistenceSnapshot(), setOf(firstMac, secondMac))
            store.clear()
            writer.submit(store.persistenceSnapshot(), emptySet())
        } finally {
            allowSave.countDown()
            writer.finish()
        }

        assertEquals(2, writes.size) // In-flight checkpoint, then the latest complete checkpoint.
        val (originalJson, originalAddresses) = writes.first()
        val original = StationDiscoveryStore().apply { restore(originalJson) }
        assertEquals(setOf(firstMac), originalAddresses)
        assertEquals(listOf(firstMac), original.snapshot().map { it.macAddress })
        val (clearedJson, clearedAddresses) = writes.last()
        val cleared = StationDiscoveryStore().apply { restore(clearedJson) }
        assertTrue(clearedAddresses.isEmpty())
        assertTrue(cleared.snapshot().isEmpty())
    }

    @Test
    fun finishingRetriesTheLatestCheckpointOnceAfterAnIoFailure() = runBlocking {
        val addresses = setOf("02:00:00:00:00:01")
        val failures = mutableListOf<Exception>()
        val saves = mutableListOf<Set<String>>()
        val writer = StationHistoryWriter(this, save = { _, seen ->
            if (failures.isEmpty()) throw IOException("temporary write failure")
            saves += seen
        }, onFailure = { failures += it })
        writer.submit(emptyList(), addresses)
        writer.finish()
        assertEquals(1, failures.size)
        assertEquals(listOf(addresses), saves)
    }
}
