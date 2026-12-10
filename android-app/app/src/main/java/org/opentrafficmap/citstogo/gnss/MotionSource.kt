package org.opentrafficmap.citstogo.gnss

/** Inertial and compass samples of the phone, delivered on the node's thread. */
internal interface MotionSource {
    /** Whether the phone has the sensors the filter needs: a gyroscope and a rotation vector. */
    fun available(): Boolean

    fun start(onImu: (ImuSample) -> Unit, onHeading: (HeadingSample) -> Unit)

    fun stop()
}
