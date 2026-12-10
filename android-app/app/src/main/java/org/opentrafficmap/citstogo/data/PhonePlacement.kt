package org.opentrafficmap.citstogo.data

import org.opentrafficmap.citstogo.srem.SremProfile

/**
 * How the phone travels, which decides how the position node finds the heading. It cannot be told apart reliably from
 * the sensors, so the user is asked.
 */
enum class PhonePlacement {
    /** Not answered yet. */
    Unset,

    /** In a mount that is fixed to the vehicle. */
    Mounted,

    /** In a pocket, bag or hand. */
    Carried;

    companion object {
        fun defaultFor(profile: SremProfile) = if (profile == SremProfile.PEDESTRIAN) Carried else Mounted

        fun encode(placement: PhonePlacement, profile: SremProfile) = "${placement.name}:${profile == SremProfile.PEDESTRIAN}"

        /** An answer holds for walking or for vehicles, whichever it was given for; for the other one it is [Unset]. */
        fun decode(text: String?, profile: SremProfile): PhonePlacement {
            val parts = text?.split(':') ?: return Unset
            if (parts.getOrNull(1) != (profile == SremProfile.PEDESTRIAN).toString()) return Unset
            return entries.firstOrNull { it.name == parts[0] } ?: Unset
        }
    }
}
