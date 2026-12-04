package org.opentrafficmap.citstogo.transport

internal enum class PermissionOrigin { Activity, Engine }

/** [answered] is false when the prompt expired without the user deciding. */
internal data class UsbPermissionResult(
    val id: Long,
    val origin: PermissionOrigin,
    val deviceName: String?,
    val granted: Boolean,
    val answered: Boolean,
)

/** Bookkeeping for the one USB permission prompt that may be open at a time. Pure and thread safe. */
internal class UsbPermissionLedger(
    private val clock: () -> Long,
    firstId: Long = 1,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    private data class Pending(val id: Long, val origin: PermissionOrigin, val device: String, val since: Long)

    private var nextId = firstId
    private var pending: Pending? = null

    val busy: Boolean
        @Synchronized get() = pending?.let { clock() - it.since < timeoutMs } == true

    /** The id of a new prompt, or null while another one is open. */
    @Synchronized
    fun begin(device: String, origin: PermissionOrigin): Long? {
        if (busy) return null
        val request = Pending(nextId++, origin, device, clock())
        pending = request
        return request.id
    }

    /** The system's answer; null if [id] is not the open prompt. */
    @Synchronized
    fun answer(id: Long, device: String?, granted: Boolean): UsbPermissionResult? =
        finish(id, device, granted, answered = true)

    /** Drops an unanswered prompt; null if [id] was already answered or cancelled. */
    @Synchronized
    fun expire(id: Long): UsbPermissionResult? = finish(id, device = null, granted = false, answered = false)

    @Synchronized
    fun cancel(id: Long) {
        if (pending?.id == id) pending = null
    }

    /** Android dismisses the prompt of a device that leaves. */
    @Synchronized
    fun detached(device: String) {
        if (pending?.device == device) pending = null
    }

    private fun finish(id: Long, device: String?, granted: Boolean, answered: Boolean): UsbPermissionResult? {
        val request = pending?.takeIf { it.id == id } ?: return null
        pending = null
        return UsbPermissionResult(id, request.origin, device ?: request.device, granted, answered)
    }

    companion object {
        const val TIMEOUT_MS = 30_000L
    }
}
