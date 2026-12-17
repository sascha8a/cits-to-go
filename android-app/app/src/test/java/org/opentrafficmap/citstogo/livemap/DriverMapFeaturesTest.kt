package org.opentrafficmap.citstogo.livemap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.intersection.DriverFixtures
import org.opentrafficmap.citstogo.intersection.Float2
import org.opentrafficmap.citstogo.intersection.intersectionScene
import org.opentrafficmap.citstogo.intersection.latLonOfIntersectionCm
import org.opentrafficmap.citstogo.intersection.positionInIntersectionCm

class DriverMapFeaturesTest {
    private val map = DriverFixtures.map

    private fun colorOf(resId: Int) = resId and 0xFFFFFF

    private fun hex(resId: Int) = "#" + colorOf(resId).toString(16).padStart(6, '0')

    @Test
    fun projectionRoundTripsWithinTenCentimetres() {
        val point = Float2(1_234f, -5_678f)
        val (lat, lon) = map.latLonOfIntersectionCm(point)

        val back = map.positionInIntersectionCm((lat * 10_000_000.0).toInt(), (lon * 10_000_000.0).toInt())

        assertEquals(point.x.toDouble(), back.x.toDouble(), 10.0)
        assertEquals(point.y.toDouble(), back.y.toDouble(), 10.0)
    }

    @Test
    fun theUnfilteredSceneDrawsEveryLaneAndLocalConnection() {
        val scene = intersectionScene(map)

        assertEquals(map.lanes.map { it.id }.toSet(), scene.lanes.map { it.id }.toSet())
        assertEquals(
            setOf(1 to 3, 1 to 5, 6 to 4, 10 to 3, 14 to 4),
            scene.connectors.map { it.lane.id to it.target.id }.toSet(),
        )
    }

    @Test
    fun everyFeatureNamesItsIntersectionAndLaneSoThatAPressCanFindTheArm() {
        val intersection = DriverIntersection(map, spat = null, visibleLaneIds = setOf(1, 3, 5, 14))

        val features = DriverMapFeatures.build(listOf(intersection), ::colorOf).features().orEmpty()

        assertTrue(features.all { it.getStringProperty(DriverMapFeatures.INTERSECTION) == DriverFixtures.key.toString() })
        val lanes = features.filter { it.getStringProperty(DriverMapFeatures.KIND) == DriverMapFeatures.LANE }
        assertEquals(setOf(1, 3, 5, 14), lanes.map { it.getNumberProperty(DriverMapFeatures.LANE_ID).toInt() }.toSet())
    }

    @Test
    fun tramLanesAreDrawnAtFullOpacityOnTheDriverMap() {
        val intersection = DriverIntersection(map, spat = null, visibleLaneIds = setOf(11))

        val features = DriverMapFeatures.build(listOf(intersection), ::colorOf).features().orEmpty()

        val tram = features.filter { it.getStringProperty(DriverMapFeatures.TYPE) == "TrackedVehicle" }
        assertTrue(tram.isNotEmpty())
        assertTrue(tram.all { it.getNumberProperty(DriverMapFeatures.ALPHA).toFloat() == 1f })
    }

    @Test
    fun drawsOnlyVisibleLanesWithPhaseColouredConnectorsAndMarksTheMatchedOnes() {
        val spat = DriverFixtures.spat(1 to listOf(DriverFixtures.green(200)))
        val intersection = DriverIntersection(map, spat, visibleLaneIds = setOf(1, 3, 5, 14), highlightedLaneIds = setOf(1))

        val features = DriverMapFeatures.build(listOf(intersection), ::colorOf).features().orEmpty()

        val (lanes, connectors) = features.partition { it.getStringProperty(DriverMapFeatures.KIND) == DriverMapFeatures.LANE }
        assertEquals(4, lanes.size)
        // 14 leads to lane 4, which is not visible.
        assertEquals(2, connectors.size)
        assertTrue(connectors.all { it.getStringProperty(DriverMapFeatures.COLOR) == hex(R.color.phase_allowed) })
        assertTrue(connectors.all { it.getBooleanProperty(DriverMapFeatures.MATCHED) })
        assertEquals(1, lanes.count { it.getBooleanProperty(DriverMapFeatures.MATCHED) })
    }
}
