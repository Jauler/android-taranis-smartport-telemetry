package crazydude.com.telemetry.manager

import crazydude.com.telemetry.operation.Zone
import crazydude.com.telemetry.utils.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtzListTest {

    @Test
    fun theTwentyFiveAtzsOfTheAip() {
        val zones = AtzList.zones(10)
        assertEquals(25, zones.size)
        assertEquals(25, zones.map { it.id }.toSet().size)
        assertTrue(zones.all { it.restriction == Zone.Restriction.ATZ && it.id.startsWith("EY") })
        val alytus = zones.single { it.id == "EYAL" }
        assertEquals("Alytus", alytus.name)
        assertEquals("2500 FT MSL", alytus.upper)
        assertEquals(762, alytus.upperMeters)
        assertEquals(10, alytus.radiusKm)
        assertTrue(alytus.message.contains("Nemunas Radio 122.455 MHz"))
    }

    @Test
    fun aCircleOfTheSafetyDistanceAroundTheCentre() {
        for (km in listOf(5, 10, 15, 20)) {
            val zone = AtzList.zones(km).single { it.id == "EYPR" }
            val c = zone.centre!!
            assertTrue(zone.contains(c.lat, c.lon))
            for (bearing in listOf(0.0, 45.0, 100.0, 190.0, 300.0)) {
                val inside = GeoUtils.computeOffset(c.lat, c.lon, km * 1000.0 * 0.98, bearing)
                val outside = GeoUtils.computeOffset(c.lat, c.lon, km * 1000.0 * 1.02, bearing)
                assertTrue("$km km, $bearing", zone.contains(inside.first, inside.second))
                assertFalse("$km km, $bearing", zone.contains(outside.first, outside.second))
            }
        }
    }
}
