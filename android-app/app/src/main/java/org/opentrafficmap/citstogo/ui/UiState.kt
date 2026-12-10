package org.opentrafficmap.citstogo.ui

import android.os.SystemClock
import org.opentrafficmap.citstogo.gnss.GnssEstimate
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.flashing.FirmwareBoard
import org.opentrafficmap.citstogo.flashing.FirmwareImage
import org.opentrafficmap.citstogo.flashing.FirmwareRelease
import org.opentrafficmap.citstogo.flashing.FlashDevice

enum class FirmwareFlashingPhase {
    LoadingRelease,
    WaitingForDevice,
    Ready,
    Downloading,
    Flashing,
    Complete,
    Error,
}

data class FirmwareFlashingState(
    val appVersion: String,
    val releaseTag: String? = null,
    val firmwareName: String? = null,
    val customFirmware: Boolean = false,
    val deviceName: String? = null,
    /** Flashable USB devices; [deviceName] is the label of the selected one. */
    val devices: List<FlashDevice> = emptyList(),
    val selectedDeviceId: String? = null,
    val availableReleases: List<FirmwareRelease> = emptyList(),
    val catalogLoading: Boolean = false,
    val boards: List<FirmwareBoard> = emptyList(),
    val selectedBoardId: String? = null,
    /** The selected board's images; the firmware choice is only shown when there is more than one. */
    val boardImages: List<FirmwareImage> = emptyList(),
    val selectedImage: FirmwareImage? = null,
    val phase: FirmwareFlashingPhase = FirmwareFlashingPhase.LoadingRelease,
    val message: String = "Loading the list of firmware releases…",
    val progress: Float = 0f,
) {
    val selectedBoard: FirmwareBoard? get() = boards.firstOrNull { it.id == selectedBoardId }
    val busy: Boolean get() = phase == FirmwareFlashingPhase.Downloading || phase == FirmwareFlashingPhase.Flashing

    companion object {
        fun initial(appVersion: String) = FirmwareFlashingState(appVersion = appVersion)
    }
}

data class DevicePosition(
    val latitudeE7: Int,
    val longitudeE7: Int,
    val accuracyM: Float?,
    val speedMetersPerSecond: Float?,
    /** 0.1 degree, 0 without a bearing. */
    val heading: Int,
    val hasHeading: Boolean,
    val timeMs: Long,
) {
    /** Course over ground in degrees; the node holds it while standing. */
    val headingDeg: Float?
        get() = if (hasHeading) heading / 10f else null
}

/**
 * The node's estimate as the screens use it. [DevicePosition.timeMs] is the fix time on the phone's clock, so that
 * age checks against it work even when that clock disagrees with the satellites.
 */
internal fun GnssEstimate.toDevicePosition(
    nowElapsedNanos: Long = SystemClock.elapsedRealtimeNanos(),
    nowMs: Long = System.currentTimeMillis(),
) = DevicePosition(
    latitudeE7 = latitudeE7,
    longitudeE7 = longitudeE7,
    accuracyM = horizontal68M.toFloat(),
    speedMetersPerSecond = speedMps?.toFloat()?.takeIf { it >= 0.5f },
    heading = headingDeg?.takeIf { headingUsable }?.let { (it * 10).roundToInt() } ?: 0,
    hasHeading = headingUsable,
    timeMs = nowMs - ageMs(nowElapsedNanos),
)

enum class TxApprovalPromptState {
    Hidden,
    Ready,
    Granting,
}

enum class AppPage(val title: String) {
    Home("Home"),
    DiscoveredStations("Discovered Stations"),
    CamBroadcast("CAM Broadcast"),
    IntersectionView("Intersection View"),
    Map("Map"),
    DriverView("Driver View"),
    Flashing("Flashing"),
    Settings("Settings"),
    Debug("Debug"),
    PacketFlow("Packet Flow"),
    Logs("Logs"),
    About("About"),
    ;

    fun visible(txApproved: Boolean, debugMenuEnabled: Boolean): Boolean = when (this) {
        AppPage.CamBroadcast -> txApproved
        AppPage.Debug -> debugMenuEnabled
        else -> true
    }
}

enum class IntersectionSortMode(val label: String) {
    FirstReceived("first received"),
    Distance("distance"),
    ;

    companion object {
        fun fromPreference(value: String?): IntersectionSortMode =
            entries.firstOrNull { it.name == value } ?: FirstReceived
    }
}

enum class SremRequestUiState(
    val label: String,
    val detail: String,
    val colorResId: Int,
    val onColorResId: Int,
) {
    SelectFirst("Select inbound lane", "Tap any MAPEM lane in the intersection view.", R.color.secondary, R.color.on_secondary),
    SelectSecond("Select connected outbound lane", "Lanes without a declared local connection are dimmed.", R.color.primary, R.color.on_primary),
    NotReady("Cannot request yet", "Start capture, approve TX, and wait for a fresh location.", R.color.warning, R.color.on_warning),
    Ready("Slide left to request green", "The request will be sent as an SREM.", R.color.primary, R.color.on_primary),
    Queued("Request queued", "Waiting for firmware transmit acknowledgement.", R.color.info, R.color.on_info),
    Transmitted("SREM transmitted", "Waiting for response or signal change.", R.color.info, R.color.on_info),
    Acknowledged("Request acknowledged", "The controller reported that it received the request.", R.color.info, R.color.on_info),
    Processing("Controller processing", "The controller is processing the request.", R.color.info, R.color.on_info),
    WatchOtherTraffic("Watch other traffic", "The controller granted limited priority with caution.", R.color.warning, R.color.on_warning),
    Granted("Request granted", "Waiting for the requested movement to become active.", R.color.success, R.color.on_success),
    WalkActive("Requested movement active", "SPATEM reports a permitted movement phase.", R.color.success, R.color.on_success),
    Rejected("Request rejected", "The controller rejected this request.", R.color.error, R.color.on_error),
    UnknownResponse("Response unclear", "The controller response could not be classified.", R.color.warning, R.color.on_warning),
    Failed("Request failed", "The SREM could not be transmitted.", R.color.error, R.color.on_error),
    TimedOut("No response observed", "No matching signal change was seen in time.", R.color.warning, R.color.on_warning),
}

fun SremRequestUiState.color(context: android.content.Context): Color = Color(ContextCompat.getColor(context, colorResId))

/** Ink colour for content drawn on top of [color]. */
fun SremRequestUiState.onColor(context: android.content.Context): Color = Color(ContextCompat.getColor(context, onColorResId))

enum class ActivityLevel { INFO, WARN, ERROR }

data class ActivityLogEntry(
    val timestamp: String,
    val level: ActivityLevel,
    val message: String,
)
