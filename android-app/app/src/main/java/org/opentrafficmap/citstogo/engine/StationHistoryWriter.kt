package org.opentrafficmap.citstogo.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.station.StationDiscoveryStore

/** Coordinator copies a coherent checkpoint; only this worker encodes and writes it. */
internal class StationHistoryWriter(
    scope: CoroutineScope,
    private val save: (String, Set<String>) -> Unit,
    private val onFailure: (Exception) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class Checkpoint(val stations: List<DiscoveredStation>, val macAddresses: Set<String>)

    // Every item is complete. A newer pending checkpoint subsumes any older one, including clears.
    private val queue = Channel<Checkpoint>(Channel.CONFLATED)
    private var latest: Checkpoint? = null // Coordinator only.
    @Volatile private var failed: Checkpoint? = null
    private val worker = scope.launch(dispatcher) {
        for (checkpoint in queue) write(checkpoint)
        failed?.let(::write)
    }

    fun submit(stations: List<DiscoveredStation>, macAddresses: Set<String>) {
        val checkpoint = Checkpoint(stations, macAddresses)
        latest = checkpoint
        queue.trySend(checkpoint)
    }

    fun retryFailed() {
        latest?.takeIf { it === failed }?.let { queue.trySend(it) }
    }

    suspend fun finish() {
        queue.close()
        worker.join()
    }

    private fun write(checkpoint: Checkpoint) {
        try {
            save(StationDiscoveryStore.encode(checkpoint.stations), checkpoint.macAddresses)
            failed = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = checkpoint
            onFailure(e)
        }
    }
}
