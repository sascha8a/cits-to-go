package org.opentrafficmap.citstogo.bridge

/** Pure lifetime policy, evaluated after each command and asynchronous terminal transition. */
object ServiceLifecycle {
    /** [recordingActive] means a live writer, not an idle recording destination armed in the repository. */
    fun hasNothingLeftToRun(
        captureWanted: Boolean,
        replayActive: Boolean,
        camBroadcasting: Boolean,
        recordingActive: Boolean,
    ): Boolean = !captureWanted && !replayActive && !camBroadcasting && !recordingActive
}
