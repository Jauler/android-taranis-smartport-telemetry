package crazydude.com.telemetry.output

import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.TestData
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class AlertsTest {

    private fun warning(bearing: Double) = Event.TrafficWarning(TestData.aircraft(7, altMeters = 900), 3240.0, bearing)

    @Test
    fun spokenWarning() {
        Locale.setDefault(Locale.US)
        assertEquals("Traffic, north-east, 3.2 kilometers, altitude 900 meters", Alerts.spokenWarning(warning(45.0)))
    }

    @Test
    fun shortWarning() {
        Locale.setDefault(Locale.US)
        assertEquals("TRAFFIC: CS7 3.2km SW, alt 900m", Alerts.shortWarning(warning(225.0)))
    }

    @Test
    fun directionsWrapAround() {
        Locale.setDefault(Locale.US)
        assertEquals("Traffic, north, 3.2 kilometers, altitude 900 meters", Alerts.spokenWarning(warning(350.0)))
        assertEquals("Traffic, north-west, 3.2 kilometers, altitude 900 meters", Alerts.spokenWarning(warning(330.0)))
    }

    @Test
    fun zoneWarningsGiveTheZoneAndItsHeights() {
        Locale.setDefault(Locale.US)
        val ctr = TestData.zone("URVI01")
        assertEquals("Authorisation zone, U R V I 0 1, from surface to 120 meters above ground", Alerts.spokenZoneWarning(ctr))
        assertEquals("AUTHORISATION ZONE: URVI01, SFC - 120m AGL", Alerts.shortZoneWarning(ctr))
        val raised = ctr.copy(name = "Kauno HE", restriction = crazydude.com.telemetry.operation.Zone.Restriction.PROHIBITED,
            lower = "51 M AGL", lowerMeters = 51, upper = "98 FT AGL", upperMeters = 30)
        // heights as published: in feet when given in feet
        assertEquals("Prohibited zone, Kauno HE, from 51 meters above ground to 98 feet above ground", Alerts.spokenZoneWarning(raised))
        assertEquals("PROHIBITED ZONE: Kauno HE, 51m AGL - 98ft AGL", Alerts.shortZoneWarning(raised))
    }

    @Test
    fun atzWarningsGiveTheSafetyDistanceAndTheUpperLimitInFeet() {
        Locale.setDefault(Locale.US)
        val alytus = crazydude.com.telemetry.manager.AtzList.zones(10).single { it.id == "EYAL" }
        assertEquals("Aerodrome zone, Alytus, within 10 kilometers, from surface to 2500 feet above sea level", Alerts.spokenZoneWarning(alytus))
        assertEquals("ATZ 10 km: Alytus (EYAL), SFC - 2500ft AMSL", Alerts.shortZoneWarning(alytus))
    }
}

