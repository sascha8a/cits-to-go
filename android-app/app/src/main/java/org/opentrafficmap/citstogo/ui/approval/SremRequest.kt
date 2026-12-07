package org.opentrafficmap.citstogo.ui.approval

import org.opentrafficmap.citstogo.gnss.Confidence
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.srem.isFreshForSrem
import org.opentrafficmap.citstogo.srem.sremPackageRequestTimeMs
import org.opentrafficmap.citstogo.ui.DevicePosition

/** The outcome of checking whether an SREM may be sent: the command to dispatch, or why it may not. */
internal sealed interface SremRequest {
    data class Ready(val command: SessionCommand.SendSrem) : SremRequest
    data object NotApproved : SremRequest
    data object NoMapGeometry : SremRequest
    data object StalePosition : SremRequest

    companion object {
        /** Checks TX approval, MAPEM geometry and position freshness, in that order, then builds the request. */
        fun build(
            txApproved: Boolean,
            snapshot: IntersectionSnapshot,
            inboundLaneId: Int,
            outboundLaneId: Int,
            position: DevicePosition?,
            profile: SremProfile,
            nowMs: Long,
        ): SremRequest {
            if (!txApproved) return NotApproved
            val map = snapshot.map ?: return NoMapGeometry
            val fix = position?.takeIf { it.isFreshForSrem(nowMs) } ?: return StalePosition
            return Ready(
                SessionCommand.SendSrem(
                    map.key.region, map.key.id, inboundLaneId, outboundLaneId,
                    fix.latitudeE7, fix.longitudeE7, fix.timeMs,
                    sremPackageRequestTimeMs(map, inboundLaneId, fix, profile, nowMs),
                    fix.heading, fix.accuracyM?.let(::accurate) == true, profile.preferenceCode,
                ),
            )
        }
    }
}

/** The same accuracy indicator as in CAM: 95 % within 5 m. */
private fun accurate(radius68M: Float): Boolean =
    Confidence.radius95(Confidence.sigmaFromRadius68(radius68M.toDouble())) <= 5.0
