package crazydude.com.telemetry.vectoring

import crazydude.com.telemetry.vectoring.Local.p
import crazydude.com.telemetry.vectoring.Local.plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RouteGeometryTest {

    /** 2 km north. */
    private val north = RouteGeometry.of(plan(0.0 to 0.0, 0.0 to 2000.0))!!
    /** 2 km north and back on the same path. */
    private val outAndBack = RouteGeometry.of(plan(0.0 to 0.0, 0.0 to 2000.0, 0.0 to 0.0))!!

    @Test
    fun measuresAlongTheLine() {
        assertEquals(2000.0, north.length, 5.0)
        val point = north.closest(p(100.0, 500.0))
        assertEquals(500.0, point.s, 5.0)
        assertEquals(100.0, point.distance, 2.0)
        assertEquals(0.0, point.bearingDeg, 0.5)
    }

    @Test
    fun theClosestPointIsAnEndBeyondIt() {
        val point = north.closest(p(0.0, 2500.0))
        assertEquals(north.length, point.s, 0.01)
        assertEquals(500.0, point.distance, 5.0)
    }

    @Test
    fun pointsAlongTheLineStayWithinItsEnds() {
        assertEquals(p(0.0, 1000.0).lat, north.pointAt(1000.0).lat, 1e-5)
        assertEquals(p(0.0, 2000.0).lat, north.pointAt(5000.0).lat, 1e-5)
        assertEquals(p(0.0, 0.0).lat, north.pointAt(-100.0).lat, 1e-5)
    }

    @Test
    fun bearings() {
        assertEquals(90.0, north.bearingTo(p(-100.0, 1000.0), 1000.0)!!, 0.5)
        assertEquals(180.0, north.bearingTo(p(0.0, 1500.0), 1000.0)!!, 0.5)
        assertNull(north.bearingTo(p(0.0, 1000.0), 1000.0))
        assertEquals(0.0, north.lineBearingAt(100.0), 0.5)
        assertEquals(180.0, outAndBack.lineBearingAt(3000.0), 0.5)
    }

    @Test
    fun repeatedWaypointsAreDropped() {
        val g = RouteGeometry.of(plan(0.0 to 0.0, 0.0 to 0.0, 0.0 to 1000.0, 0.0 to 1000.0, 1000.0 to 1000.0))!!
        assertEquals(2000.0, g.length, 5.0)
        assertEquals(90.0, g.lineBearingAt(1500.0), 0.5)
    }

    @Test
    fun noLineWithoutTwoDistinctWaypoints() {
        assertNull(RouteGeometry.of(plan(0.0 to 0.0)))
        assertNull(RouteGeometry.of(plan(0.0 to 0.0, 0.0 to 0.0)))
        assertNotNull(RouteGeometry.of(plan(0.0 to 0.0, 0.0 to 10.0)))
    }

    @Test
    fun theWholeLineTakesThePartNearestTheStartWhenTwoAreAsClose() {
        // the outbound leg and the way back are the same path
        assertEquals(500.0, outAndBack.closest(p(10.0, 500.0), preferStart = true).s, 5.0)
    }

    @Test
    fun aWindowKeepsThePartOfTheLineTheAircraftIsOn() {
        // on the way back, at 3500 m along the line, the outbound leg is just as close
        val point = outAndBack.closest(p(10.0, 500.0), sHint = 3400.0, window = 200.0)
        assertEquals(3500.0, point.s, 5.0)
        assertEquals(10.0, point.distance, 2.0)
    }

    @Test
    fun outsideTheWindowTheClosestIsItsEdge() {
        val point = north.closest(p(0.0, 1500.0), sHint = 500.0, window = 200.0)
        assertEquals(700.0, point.s, 5.0)
        assertEquals(800.0, point.distance, 5.0)
    }
}
