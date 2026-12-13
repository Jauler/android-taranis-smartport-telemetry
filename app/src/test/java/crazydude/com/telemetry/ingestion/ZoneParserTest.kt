package crazydude.com.telemetry.ingestion

import crazydude.com.telemetry.operation.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoneParserTest {

    // a few zones of the real utm/uas.geojson, as downloaded in December 2026
    private val zones by lazy {
        ZoneParser.parse(javaClass.getResource("/utm/uas_sample.geojson")!!.readText()).associateBy { it.id }
    }

    @Test
    fun readsEveryZone() {
        assertEquals(setOf("URVI01", "UP0001", "URKA18", "A646426", "A724626", "A724726", "EYP239_"), zones.keys)
    }

    @Test
    fun leavesOutTheZoneAroundTheWholeWorld() {
        // "Outside Lithuania" (EYVLOUT) is in the document, but not among the zones
        assertTrue(javaClass.getResource("/utm/uas_sample.geojson")!!.readText().contains("EYVLOUT"))
        assertFalse(zones.containsKey("EYVLOUT"))
    }

    @Test
    fun readsTheProperties() {
        val z = zones.getValue("URVI01")
        assertEquals("URVI01", z.name)
        assertEquals(Zone.Restriction.REQ_AUTHORISATION, z.restriction)
        assertEquals("Air traffic", z.reason)
        assertEquals("SFC", z.lower)
        assertEquals("120 M AGL", z.upper)
        assertEquals(0, z.lowerMeters)
        assertEquals(120, z.upperMeters)
        assertNull(z.validFromMs)
        assertNull(z.validToMs)
        // the English message, without its HTML link
        assertEquals("Flights are permitted according to the requirements of the open or specific category.", z.message)
        assertEquals(Zone.Restriction.PROHIBITED, zones.getValue("UP0001").restriction)
        assertEquals(Zone.Restriction.NO_RESTRICTION, zones.getValue("A646426").restriction)
    }

    @Test
    fun readsTheGeometryInLatitudeLongitudeOrder() {
        assertTrue(zones.getValue("URVI01").contains(54.6, 25.2))
        assertFalse(zones.getValue("URVI01").contains(54.7, 25.35))
        assertTrue(zones.getValue("UP0001").contains(54.67796, 25.26831))
        // the hole of URKA18 and a point of its outline
        assertEquals(2, zones.getValue("URKA18").polygons[0].size)
        assertFalse(zones.getValue("URKA18").contains(54.96467, 24.07430))
        assertTrue(zones.getValue("URKA18").contains(54.88414, 23.94739))
        // both parts of a MultiPolygon
        assertEquals(2, zones.getValue("EYP239_").polygons.size)
        assertTrue(zones.getValue("EYP239_").contains(53.94272, 23.70914))
        assertTrue(zones.getValue("EYP239_").contains(53.97399, 24.05209))
    }

    @Test
    fun readsTheValidityOfTemporaryZones() {
        val z = zones.getValue("A646426")
        assertEquals(ZoneParser.parseTime("2026-09-28T12:50:00.000Z"), z.validFromMs)
        assertEquals(ZoneParser.parseTime("2026-12-30T08:00:00.000Z"), z.validToMs)
        assertEquals(1798617600000L, z.validToMs)
        assertEquals(30, z.upperMeters)
        assertEquals("98 FT AGL", z.upper)
    }

    @Test
    fun readsTheColours() {
        // "#00000000" and "#bcbc56dd": CSS order, alpha last
        assertEquals(0x00000000, zones.getValue("URVI01").fillColor)
        assertEquals(0xDDBCBC56.toInt(), zones.getValue("URVI01").strokeColor)
        assertEquals(0x55FCE300, ZoneParser.parseColor("#fce30055"))
        assertEquals(0x4CFF0000, ZoneParser.parseColor("rgba(255,0,0,0.3)"))
        assertEquals(0xFF102030.toInt(), ZoneParser.parseColor("#102030"))
        assertNull(ZoneParser.parseColor("nonsense"))
        assertNull(ZoneParser.parseColor(""))
    }

    @Test(expected = Exception::class)
    fun refusesWhatIsNotAFeatureCollection() {
        ZoneParser.parse("<!DOCTYPE html><html><title>Just a moment...</title></html>")
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesOtherJson() {
        ZoneParser.parse("""{"type": "Feature"}""")
    }
}
