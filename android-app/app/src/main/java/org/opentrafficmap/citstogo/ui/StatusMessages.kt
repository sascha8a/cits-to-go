package org.opentrafficmap.citstogo.ui

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/** Short status messages for the user, from any screen or from the session engine. */
internal class StatusMessages {
    // Buffered so a message raised while the Activity is paused (e.g. under a permission dialog) still shows once.
    private val pending = Channel<String>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val mutableLast = MutableStateFlow("")

    /** The latest message, kept for the CAM page's event log. */
    val last: StateFlow<String> = mutableLast.asStateFlow()

    /** Each message once, for the app-wide snackbar; collect from a single place. */
    val messages: Flow<String> = pending.receiveAsFlow()

    fun show(message: String) {
        mutableLast.value = message
        pending.trySend(message)
    }
}
