package org.opentrafficmap.citstogo.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Replacement hosts share storage: the next run cannot restore until the old run has flushed. */
internal class SessionRunQueue {
    private var lastRun: Job? = null

    @Synchronized
    fun launch(scope: CoroutineScope, run: suspend () -> Unit): Job {
        val previous = lastRun
        return scope.launch {
            previous?.join()
            run()
        }.also { lastRun = it }
    }
}
