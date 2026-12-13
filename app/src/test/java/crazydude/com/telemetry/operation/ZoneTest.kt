package crazydude.com.telemetry.operation

import crazydude.com.telemetry.maps.Position
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoneTest {

    private fun ring(vararg p: Pair<Double, Double>) = p.map { Position(it.first, it.second) }

    @Test
    fun containsPointsInsideTheOutlineOnly() {
        val zone = TestData.zone("Z", 54.0, 25.0, halfDeg = 0.1)
        assertTrue(zone.contains(54.0, 25.0))
        assertTrue(zone.contains(54.09, 24.91))
        assertFalse(zone.contains(54.11, 25.0))
        assertFalse(zone.contains(54.0, 25.2))
    }

    @Test
    fun holesAreOutside() {
        val outer = ring(0.0 to 0.0, 0.0 to 10.0, 10.0 to 10.0, 10.0 to 0.0)
        val hole = ring(4.0 to 4.0, 4.0 to 6.0, 6.0 to 6.0, 6.0 to 4.0)
        val zone = TestData.zone("Z").copy(polygons = listOf(listOf(outer, hole)))
        assertTrue(zone.contains(2.0, 2.0))
        assertFalse(zone.contains(5.0, 5.0))
    }

    @Test
    fun anyPolygonOfAMultiPolygon() {
        val a = ring(0.0 to 0.0, 0.0 to 1.0, 1.0 to 1.0, 1.0 to 0.0)
        val b = ring(5.0 to 5.0, 5.0 to 6.0, 6.0 to 6.0, 6.0 to 5.0)
        val zone = TestData.zone("Z").copy(polygons = listOf(listOf(a), listOf(b)))
        assertTrue(zone.contains(0.5, 0.5))
        assertTrue(zone.contains(5.5, 5.5))
        assertFalse(zone.contains(3.0, 3.0))
    }

    @Test
    fun concaveOutline() {
        // a U: the gap between its arms is outside
        val u = ring(0.0 to 0.0, 0.0 to 3.0, 3.0 to 3.0, 3.0 to 2.0, 1.0 to 2.0, 1.0 to 1.0, 3.0 to 1.0, 3.0 to 0.0)
        val zone = TestData.zone("Z").copy(polygons = listOf(listOf(u)))
        assertTrue(zone.contains(0.5, 1.5))
        assertFalse(zone.contains(2.0, 1.5))
        assertTrue(zone.contains(2.0, 0.5))
    }

    @Test
    fun temporaryZonesAreActiveOnlyInTheirTime() {
        val zone = TestData.zone("Z", validFromMs = 1000, validToMs = 2000)
        assertFalse(zone.activeAt(999))
        assertTrue(zone.activeAt(1000))
        assertTrue(zone.activeAt(1999))
        assertFalse(zone.activeAt(2000))
        assertTrue(TestData.zone("P").activeAt(0))
    }
}
