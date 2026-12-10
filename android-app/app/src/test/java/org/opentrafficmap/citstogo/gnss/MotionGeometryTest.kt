package org.opentrafficmap.citstogo.gnss

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sin
import kotlin.math.cos

class MotionGeometryTest {
    private val identity = MotionGeometry.rotationMatrix(0.0, 0.0, 0.0)

    @Test
    fun aPhoneLyingFlatWithItsTopToTheNorthPointsNorth() {
        assertEquals(0.0, MotionGeometry.forwardAzimuthDeg(identity), 1e-6)
    }

    @Test
    fun turningTheFlatPhoneCounterClockwiseTurnsTheCompassDirectionTheOtherWay() {
        val quarterTurn = Math.toRadians(90.0)
        val r = MotionGeometry.rotationMatrix(0.0, 0.0, sin(quarterTurn / 2))
        assertEquals(270.0, MotionGeometry.forwardAzimuthDeg(r), 1e-6)
    }

    @Test
    fun anUprightPhoneUsesItsBackAsTheForwardDirection() {
        // Pitched up by 90 degrees about the east axis: the screen faces south, the back faces north.
        val r = MotionGeometry.rotationMatrix(sin(Math.PI / 4), 0.0, 0.0)
        assertEquals(0.0, MotionGeometry.forwardAzimuthDeg(r), 1e-6)
    }

    @Test
    fun yawRateIsClockwiseSeenFromAbove() {
        // The gyroscope reports counter-clockwise rotation about the vertical axis as positive.
        assertEquals(-0.3, MotionGeometry.yawRateClockwise(0.0, 0.0, 0.3, identity), 1e-9)
        val upright = MotionGeometry.rotationMatrix(sin(Math.PI / 4), 0.0, 0.0)
        // For the upright phone the vertical axis is the device y axis.
        assertEquals(-0.3, MotionGeometry.yawRateClockwise(0.0, 0.3, 0.0, upright), 1e-9)
    }

    @Test
    fun accelerationIsRotatedIntoEastAndNorth() {
        val quarterTurn = Math.toRadians(90.0)
        val r = MotionGeometry.rotationMatrix(0.0, 0.0, sin(quarterTurn / 2), cos(quarterTurn / 2))
        // The device y axis now points west, so a push along it is westward.
        val (east, north) = MotionGeometry.worldHorizontal(0.0, 1.0, 0.0, r)
        assertEquals(-1.0, east, 1e-9)
        assertEquals(0.0, north, 1e-9)
    }
}
