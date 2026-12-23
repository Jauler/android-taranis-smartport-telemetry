package crazydude.com.telemetry.operation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TrafficMergerTest {

    private fun fr24(callsign: String = "", registration: String = "", fix: Long? = 100, alt: Int? = 1000, id: String = "fr24:1") =
        TestData.aircraft(1).copy(id = id, callsign = callsign, registration = registration, fixTimeS = fix, altMeters = alt)

    private fun https(callsign: String = "", fix: Long? = 105, alt: Int? = 1100, accuracy: Float? = 0f, id: String = "https:A") = Aircraft(
        id, 55.5f, 25.5f, alt, 300, 45, callsign, "", "", "JET", "", false, 3f, setOf(TrafficSource.HTTPS), fix, accuracy
    )

    private fun one(a: Aircraft, b: Aircraft) = TrafficMerger.merge(listOf(a), listOf(b)).single()
    private fun count(a: Aircraft, b: Aircraft) = TrafficMerger.merge(listOf(a), listOf(b)).size

    @Test
    fun theSameCallsignOrRegistrationIsTheSameAircraft() {
        assertEquals(1, count(fr24("LOT7LK"), https(" lot7lk")))
        assertEquals(1, count(fr24("", "SP-PMT"), https("SPPMT")))
        assertEquals(1, count(fr24("SP-PMT", ""), https("").copy(registration = "SPPMT")))
        assertEquals(1, count(fr24("ABC1", "SP-PMT"), https("XYZ").copy(registration = "SPPMT")))
        assertEquals(2, count(fr24("LOT7LK", "SP-LRA"), https("LOT7L")))
    }

    @Test
    fun emptyNamesMatchNothing() {
        assertEquals(2, count(fr24("", ""), https("")))
        assertEquals(2, count(fr24("-", ""), https(" ")))
    }

    @Test
    fun eachAircraftIsMatchedOnce() {
        val merged = TrafficMerger.merge(
            listOf(fr24("A1"), fr24("A1", id = "fr24:2"), fr24("B1", id = "fr24:3")), listOf(https("A1"), https("C1", id = "https:C"))
        )
        assertEquals(listOf("fr24:1", "fr24:2", "fr24:3", "https:C"), merged.map { it.id })
        assertEquals(listOf(2, 1, 1, 1), merged.map { it.sources.size })
    }

    @Test
    fun takesTheNewerFixAndTheDetailsOfEither() {
        val newer = one(fr24("A1", "REG1"), https("A1"))
        assertEquals("fr24:1", newer.id)
        assertEquals(55.5f, newer.lat)
        assertEquals(1100, newer.altMeters)
        assertEquals(300, newer.speedKmh)
        assertEquals(45, newer.track)
        assertEquals("REG1", newer.registration)
        assertEquals("A320", newer.aircraftType)
        assertEquals("VNO → RIX", newer.route)
        assertEquals(setOf(TrafficSource.FR24, TrafficSource.HTTPS), newer.sources)
        val older = one(fr24("A1", fix = 106), https("A1"))
        assertEquals(1000, older.altMeters)
        assertEquals("fr24:1", older.id)
    }

    @Test
    fun aPoorPositionHasToBeMuchNewer() {
        assertEquals(1000, one(fr24("A1"), https("A1", fix = 130, accuracy = 1205f)).altMeters)
        assertEquals(1100, one(fr24("A1"), https("A1", fix = 131, accuracy = 1205f)).altMeters)
        assertEquals(1100, one(fr24("A1"), https("A1", fix = 101, accuracy = 500f)).altMeters)
        assertEquals(1000, one(fr24("A1", fix = null), https("A1", accuracy = 1205f)).altMeters)
    }

    @Test
    fun anUnknownAltitudeIsTakenFromTheOther() {
        assertEquals(1000, one(fr24("A1"), https("A1", alt = null)).altMeters)
    }

    @Test
    fun oneSourceAloneIsPassedOn() {
        val list = listOf(fr24("A1"))
        assertSame(list, TrafficMerger.merge(list, emptyList()))
        assertSame(list, TrafficMerger.merge(emptyList(), list))
    }
}
