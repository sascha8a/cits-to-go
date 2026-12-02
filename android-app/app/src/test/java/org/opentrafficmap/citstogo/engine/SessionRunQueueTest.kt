package org.opentrafficmap.citstogo.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionRunQueueTest {
    @Test
    fun replacementRestoreWaitsForPreviousFlushWithoutBlockingTheDispatcher() = runBlocking {
        val queue = SessionRunQueue()
        val teardown = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val first = queue.launch(this) {
            order += "finalizing"
            teardown.await()
            order += "flushed"
        }
        val replacement = queue.launch(this) { order += "restored" }
        try {
            yield()
            assertEquals(listOf("finalizing"), order)
        } finally {
            teardown.complete(Unit)
        }
        first.join()
        replacement.join()
        assertEquals(listOf("finalizing", "flushed", "restored"), order)
    }
}
