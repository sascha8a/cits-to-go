package org.opentrafficmap.citstogo.engine

import org.opentrafficmap.citstogo.data.LinkState
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.transport.LinkFailure
import org.opentrafficmap.citstogo.transport.UsbCandidate
import org.opentrafficmap.citstogo.transport.UsbCandidates

internal data class LinkCandidate(val usb: UsbCandidate, val hasPermission: Boolean)

/** What the platform looks like right now. */
internal data class LinkEnvironment(
    val candidates: List<LinkCandidate> = emptyList(),
    val bluetoothPermitted: Boolean = true,
    /** False while any USB permission prompt, from the app or from here, is unanswered. */
    val permissionPromptFree: Boolean = true,
)

internal sealed interface LinkEvent {
    data object Start : LinkEvent
    data object Timer : LinkEvent
    /** The Activity came to the foreground. */
    data object Resumed : LinkEvent
    /** The user asked to try again. */
    data object RetryRequested : LinkEvent
    data class Attached(val device: String) : LinkEvent
    /** [device] is null when Android did not say which one. */
    data class Detached(val device: String?) : LinkEvent
    /** [answered] is false when the prompt expired without the user deciding. */
    data class PermissionResult(val device: String?, val granted: Boolean, val answered: Boolean) : LinkEvent
    data object Opened : LinkEvent
    data object Verified : LinkEvent
    data class Failed(val failure: LinkFailure, val detail: String) : LinkEvent
}

internal sealed interface LinkAction {
    /** [device] is null for Bluetooth. */
    data class Open(val device: String?) : LinkAction
    data class RequestPermission(val device: String) : LinkAction
}

/** What the engine has to do, in this order: close, publish [link], run [action], schedule [timerMs]. */
internal data class LinkStep(
    /** Non-null: abandon the current attempt, for this reason. */
    val close: String? = null,
    /** Non-null: the new waiting state. Opening and Connected are reported by the attempt itself. */
    val link: LinkState? = null,
    val action: LinkAction? = null,
    /** Delay until the next [LinkEvent.Timer]; null stops the timer. */
    val timerMs: Long? = null,
    /** Non-null when a decision changed and is worth a log line. */
    val note: String? = null,
)

/**
 * All policy of one requested receiver link: which device, when to prompt, when to retry and when to give up.
 * While no receiver is verified it polls every [pollMs]; after [giveUpMs] it stops and reports
 * [LinkState.Failed] until a plug-in, a resume or a retry re-arms it. A null [giveUpMs] never stops.
 *
 * A freshly plugged USB device gets [SETTLE_MS] to boot before it is opened. One that still drops off the bus
 * [MAX_RESETS] times in a row right after being opened is given up on until it has been quiet for [QUIET_MS].
 * Not thread safe; the session coordinator owns it.
 */
internal class LinkSupervisor(
    private val mode: ConnectionMode,
    private val requestedDevice: String?,
    /** Started by a plug-in, so even the devices present at the start have only just appeared. */
    private val automatic: Boolean = false,
    /** Pause between attempts while no receiver is verified. */
    private val pollMs: Long = POLL_MS,
    /** Length of a retry window; null never gives up. */
    private val giveUpMs: Long? = GIVE_UP_MS,
    private val clock: () -> Long,
) {
    private enum class Phase { Idle, Opening, Unverified, Verified, GaveUp }

    private var phase = Phase.Idle
    /** The device in use or last chosen; keeps an explicit pick across retries. */
    var boundDevice: String? = null
        private set
    private var boundIsPick = false
    /** End of the current retry window; null while verified. */
    private var deadline: Long? = newDeadline()
    private var cause = LinkFailure.NoDevice
    private var detail = ""
    private val prompted = mutableSetOf<String>()
    private val denied = mutableSetOf<String>()
    private val unanswered = mutableSetOf<String>()
    private val noDataCount = mutableMapOf<String, Int>()
    private val excluded = mutableSetOf<String>()
    private var lastNote: String? = null
    /** When each attached USB device may be opened. */
    private val readyAt = mutableMapOf<String, Long>()
    private var devicesListed = false
    /** The device opened last and when, until it proves to be a receiver. */
    private var unverifiedOpen: Pair<String, Long>? = null
    private var resets = 0
    private var lastResetAt = 0L

    fun on(event: LinkEvent, env: LinkEnvironment): LinkStep = when (event) {
        LinkEvent.Start -> evaluate(env)
        LinkEvent.Timer -> onTimer(env)
        LinkEvent.Resumed -> onResumed(env)
        LinkEvent.RetryRequested -> {
            resets = 0
            prompted.clear()
            denied.clear()
            unanswered.clear()
            if (phase == Phase.Idle || phase == Phase.GaveUp) rearm(env, "retry requested") else step()
        }
        is LinkEvent.Attached -> onAttached(event.device, env)
        is LinkEvent.Detached -> onDetached(event.device)
        is LinkEvent.PermissionResult -> onPermission(event, env)
        LinkEvent.Opened -> {
            if (phase == Phase.Opening) phase = Phase.Unverified
            step()
        }
        LinkEvent.Verified -> {
            phase = Phase.Verified
            deadline = null
            unverifiedOpen = null
            resets = 0
            boundDevice?.let(noDataCount::remove)
            step(note = noteOnce("receiver verified: device=$boundDevice"))
        }
        is LinkEvent.Failed -> onFailure(event.failure, event.detail, env)
    }

    private fun onTimer(env: LinkEnvironment): LinkStep = when (phase) {
        Phase.Idle -> evaluate(env)
        // An open that is still running when the window closes is abandoned.
        Phase.Opening -> if (expired()) giveUp(close = "no connection within the retry window") else step()
        // An open port is left to its own, shorter, verification deadline.
        Phase.Unverified, Phase.Verified, Phase.GaveUp -> step()
    }

    private fun onResumed(env: LinkEnvironment): LinkStep {
        // A prompt that expired may never have been visible, so it is worth asking again. A refusal is not.
        prompted.removeAll(unanswered)
        unanswered.clear()
        return when {
            // A plug-in also resumes the Activity, so this must not restart a reset loop.
            resetting() -> step()
            phase == Phase.Idle -> rearm(env, "app resumed")
            phase == Phase.GaveUp && denied.isEmpty() -> rearm(env, "app resumed")
            else -> step()
        }
    }

    private fun onAttached(device: String, env: LinkEnvironment): LinkStep {
        if (mode != ConnectionMode.USB || (phase != Phase.Idle && phase != Phase.GaveUp)) return step()
        readyAt[device] = clock() + SETTLE_MS
        if (resetting()) return step()
        val candidate = env.candidates.firstOrNull { it.usb.name == device } ?: return step()
        // A USB stick or keyboard plugged into the same hub must not restart a search.
        if (!candidate.usb.support.automatic && device != requestedDevice) return step()
        prompted.remove(device)
        denied.remove(device)
        unanswered.remove(device)
        return rearm(env, "$device attached")
    }

    private fun onDetached(device: String?): LinkStep {
        if (device != null) readyAt.remove(device)
        // Still bouncing after giving up: the quiet period starts over.
        if (resetting()) {
            lastResetAt = clock()
            return step()
        }
        val bound = boundDevice
        if (mode != ConnectionMode.USB || bound == null || (device != null && device != bound)) return step()
        readyAt.remove(bound)
        val reset = unverifiedOpen?.let { (name, at) -> name == bound && clock() - at <= RESET_DETECT_MS } == true
        unverifiedOpen = null
        if (reset) {
            if (clock() - lastResetAt > QUIET_MS) resets = 0
            resets++
            lastResetAt = clock()
        }
        prompted.remove(bound)
        denied.remove(bound)
        unanswered.remove(bound)
        noDataCount.remove(bound)
        boundDevice = null
        boundIsPick = false
        if (resetting()) {
            cause = LinkFailure.DeviceResetting
            detail = "$bound dropped off the bus $resets times right after being opened"
            return giveUp(close = "device detached")
        }
        phase = Phase.Idle
        deadline = newDeadline()
        cause = LinkFailure.NoDevice
        detail = "USB device detached"
        // Not evaluated yet: the platform may still list the device that just left.
        return step(close = "device detached", link = LinkState.WaitingForDevice, note = noteOnce("$bound detached"))
    }

    private fun onPermission(event: LinkEvent.PermissionResult, env: LinkEnvironment): LinkStep {
        if (mode != ConnectionMode.USB) return step()
        val device = event.device ?: boundDevice ?: return step()
        if (phase != Phase.Idle && phase != Phase.GaveUp) return step()
        if (event.granted) {
            denied.remove(device)
            unanswered.remove(device)
            return rearm(env, "permission granted for $device")
        }
        if (device != boundDevice) return step()
        cause = LinkFailure.PermissionDenied
        if (!event.answered) {
            unanswered += device
            detail = "The USB permission prompt got no answer"
            return step()
        }
        denied += device
        detail = "USB permission was denied"
        return giveUp()
    }

    private fun onFailure(failure: LinkFailure, message: String, env: LinkEnvironment): LinkStep {
        if (phase == Phase.GaveUp) return step()
        // A lost receiver gets a fresh window.
        if (phase == Phase.Verified) deadline = newDeadline()
        phase = Phase.Idle
        cause = failure
        detail = message
        // Retrying a foreign device that another driver owns would only fight that driver.
        if (boundIsPick && (failure == LinkFailure.InterfaceBusy || failure == LinkFailure.NotSerial)) return giveUp()
        boundDevice?.let { device ->
            if (failure == LinkFailure.NoCtgData) {
                val count = (noDataCount[device] ?: 0) + 1
                noDataCount[device] = count
                val alternative = env.candidates.any {
                    it.usb.name != device && it.usb.name !in excluded && it.usb.support.automatic
                }
                if (count >= NO_DATA_ATTEMPTS && alternative) {
                    excluded += device
                    boundDevice = null
                }
            }
        }
        if (expired()) return giveUp()
        return step(link = retry(), note = noteOnce("attempt failed: $failure device=$boundDevice detail=$message"))
    }

    private fun rearm(env: LinkEnvironment, reason: String): LinkStep {
        phase = Phase.Idle
        deadline = newDeadline()
        excluded.clear()
        noDataCount.clear()
        lastNote = null
        val step = evaluate(env)
        return step.copy(note = listOfNotNull("re-armed: $reason", step.note).joinToString("; "))
    }

    private fun evaluate(env: LinkEnvironment): LinkStep {
        if (phase != Phase.Idle) return step()
        if (expired()) return giveUp()
        return if (mode == ConnectionMode.BLUETOOTH) evaluateBluetooth(env) else evaluateUsb(env)
    }

    private fun evaluateBluetooth(env: LinkEnvironment): LinkStep {
        if (!env.bluetoothPermitted) {
            cause = LinkFailure.PermissionDenied
            detail = "Grant Bluetooth permission in the app"
            return step(link = LinkState.WaitingForPermission(), note = noteOnce("Bluetooth permission missing"))
        }
        phase = Phase.Opening
        return step(action = LinkAction.Open(null), note = noteOnce("opening Bluetooth"))
    }

    private fun resetting(): Boolean = resets >= MAX_RESETS && clock() - lastResetAt < QUIET_MS

    private fun trackAppearance(env: LinkEnvironment) {
        val settle = if (devicesListed || automatic) SETTLE_MS else 0L
        env.candidates.forEach { readyAt.getOrPut(it.usb.name) { clock() + settle } }
        readyAt.keys.retainAll(env.candidates.mapTo(HashSet()) { it.usb.name })
        devicesListed = true
    }

    private fun evaluateUsb(env: LinkEnvironment): LinkStep {
        trackAppearance(env)
        // Exclusions only steer towards another receiver; without one they are ignored.
        val usable = env.candidates.filter { it.usb.name !in excluded }
            .takeIf { remaining -> remaining.any { it.usb.support.automatic } } ?: env.candidates
        val chosen = UsbCandidates.choose(usable, boundDevice ?: requestedDevice) { it.usb }
        val attached = env.candidates.sortedBy { it.usb.name }.joinToString { "${it.usb.name} ${it.usb.support}" }
        if (chosen == null) {
            boundDevice = null
            boundIsPick = false
            cause = LinkFailure.NoDevice
            detail = "No CITS-to-go receiver found"
            return step(
                link = LinkState.WaitingForDevice,
                note = noteOnce("no Espressif receiver and no attached pick; requested=$requestedDevice attached=$attached"),
            )
        }
        val name = chosen.usb.name
        boundDevice = name
        boundIsPick = !chosen.usb.support.automatic
        val choice = "chosen=$name requested=$requestedDevice attached=$attached"
        val settleMs = readyAt.getValue(name) - clock()
        if (settleMs > 0) {
            return step(link = LinkState.WaitingForDevice, note = noteOnce("letting $name boot; $choice"))
                .copy(timerMs = settleMs)
        }
        if (chosen.hasPermission) {
            phase = Phase.Opening
            unverifiedOpen = name to clock()
            return step(action = LinkAction.Open(name), note = noteOnce("opening; $choice"))
        }
        cause = LinkFailure.PermissionDenied
        if (name in denied) return giveUp()
        if (detail.isEmpty() || name !in prompted) detail = "USB permission is missing"
        val prompt = name !in prompted && env.permissionPromptFree
        if (prompt) prompted += name
        return step(
            link = LinkState.WaitingForPermission(name),
            action = LinkAction.RequestPermission(name).takeIf { prompt },
            note = noteOnce("waiting for permission; $choice"),
        )
    }

    private fun giveUp(close: String? = null): LinkStep {
        phase = Phase.GaveUp
        if (close != null && detail.isEmpty()) {
            cause = LinkFailure.IoError
            detail = "The connection attempt did not finish"
        }
        return LinkStep(
            close = close,
            link = LinkState.Failed(cause, detail),
            note = noteOnce("giving up: $cause device=$boundDevice detail=$detail"),
        )
    }

    private fun retry() = LinkState.Retry(cause, detail, deadline)

    private fun newDeadline(): Long? = giveUpMs?.let { clock() + it }

    private fun expired(): Boolean = deadline?.let { clock() >= it } == true

    private fun step(
        close: String? = null,
        link: LinkState? = null,
        action: LinkAction? = null,
        note: String? = null,
    ) = LinkStep(close, link, action, pollMs.takeIf { phase != Phase.Verified && phase != Phase.GaveUp }, note)

    /** The poll repeats the same decision every second; only changes are logged. */
    private fun noteOnce(note: String): String? = note.takeIf { it != lastNote }?.also { lastNote = it }

    companion object {
        const val POLL_MS = 1_000L
        const val GIVE_UP_MS = 30_000L
        const val NO_DATA_ATTEMPTS = 3
        const val SETTLE_MS = 1_000L
        /** A detach this soon after opening an unverified device counts as the device resetting. */
        const val RESET_DETECT_MS = 3_000L
        const val MAX_RESETS = 3
        const val QUIET_MS = 10_000L
    }
}
