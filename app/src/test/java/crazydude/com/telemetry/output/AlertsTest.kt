package crazydude.com.telemetry.output

import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.TestData
import crazydude.com.telemetry.vectoring.VectorCue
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
    fun anUnknownAltitudeIsSaid() {
        Locale.setDefault(Locale.US)
        val w = Event.TrafficWarning(TestData.aircraft(7).copy(altMeters = null), 3240.0, 45.0)
        assertEquals("Traffic, north-east, 3.2 kilometers, altitude unknown", Alerts.spokenWarning(w))
        assertEquals("TRAFFIC: CS7 3.2km NE, alt unknown", Alerts.shortWarning(w))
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

    @Test
    fun vectoringCues() {
        // the numbers do not follow the phone's language
        Locale.setDefault(Locale("lt", "LT"))
        assertEquals("Heading zero four five", Alerts.spokenVector(VectorCue.Heading(45, null)))
        assertEquals("Heading two seven zero, route 400 meters", Alerts.spokenVector(VectorCue.Heading(270, 412)))
        // the distance left along the route is not said
        assertEquals("On route, heading three six zero", Alerts.spokenVector(VectorCue.Reassurance(360, null, 2080)))
        assertEquals("Heading zero four five, route 400 meters", Alerts.spokenVector(VectorCue.Reassurance(45, 400, 12_300)))
        assertEquals("Armed, following River run", Alerts.spokenVector(VectorCue.Armed("River run")))
        assertEquals("Returning along route", Alerts.spokenVector(VectorCue.Returning(940)))
        assertEquals("Resuming route", Alerts.spokenVector(VectorCue.Resuming(3000)))
        assertEquals("Route complete", Alerts.spokenVector(VectorCue.RouteComplete))
        assertEquals("No position", Alerts.spokenVector(VectorCue.NoPosition))
    }

    @Test
    fun vectoringTellsTheLineOfSightRoundedUp() {
        Locale.setDefault(Locale("lt", "LT"))
        assertEquals("Heading zero four five, arlos 130", Alerts.spokenVector(VectorCue.Heading(45, null, 121)))
        assertEquals("Heading zero four five, arlos 120", Alerts.spokenVector(VectorCue.Heading(45, null, 120)))
        assertEquals("Heading two seven zero, route 400 meters, arlos 0", Alerts.spokenVector(VectorCue.Heading(270, 412, -3)))
        assertEquals("Heading zero four five, arlos minus 20", Alerts.spokenVector(VectorCue.Heading(45, null, -27)))
        assertEquals("On route, heading three six zero, arlos 1250",
            Alerts.spokenVector(VectorCue.Reassurance(360, null, 2080, 1241)))
        // far from the line too
        assertEquals("Heading zero four five, route 400 meters, arlos 130",
            Alerts.spokenVector(VectorCue.Reassurance(45, 400, 12_300, 121)))
        // not in the toasts: the map has its own readout of it
        assertEquals("HDG 045°", Alerts.shortVector(VectorCue.Heading(45, null, 121)))
        assertEquals("On route · HDG 045° · 2.1 km", Alerts.shortVector(VectorCue.Reassurance(45, null, 2080, -27)))
    }

    @Test
    fun vectoringToasts() {
        Locale.setDefault(Locale("lt", "LT"))
        assertEquals("HDG 045°", Alerts.shortVector(VectorCue.Heading(45, null)))
        assertEquals("HDG 270° · route 400 m", Alerts.shortVector(VectorCue.Heading(270, 412)))
        assertEquals("On route · HDG 045° · 2.1 km", Alerts.shortVector(VectorCue.Reassurance(45, null, 2080)))
        assertEquals("Armed · River run", Alerts.shortVector(VectorCue.Armed("River run")))
        assertEquals("Returning · 2.1 km", Alerts.shortVector(VectorCue.Returning(2080)))
        assertEquals("Route start", Alerts.shortVector(VectorCue.RouteStart))
    }
}
