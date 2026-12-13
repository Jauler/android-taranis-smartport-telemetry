package crazydude.com.telemetry.operation.monitors

import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.Flight
import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TelemetryFrame
import crazydude.com.telemetry.operation.TestData
import crazydude.com.telemetry.operation.Zone
import crazydude.com.telemetry.operation.processors.FreshnessProcessor
import crazydude.com.telemetry.operation.processors.TrackProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class ZoneMonitorTest {

    private var now = 100_000L
    private val warnings = ArrayList<Zone>()
    private val inside = TestData.home
    private val outside = Position(TestData.home.lat + 0.05, TestData.home.lon)

    private fun operation(kind: Flight.Kind = Flight.Kind.LIVE, vararg zones: Zone): FlightOperation {
        val op = FlightOperation(listOf(TrackProcessor(), FreshnessProcessor()), listOf(ZoneMonitor())) { now }
        op.subscribeEvents(Executor { it.run() }) { if (it is Event.ZoneWarning) warnings.add(it.zone) }
        op.submit(Sample.Zones(zones.toList(), 0))
        op.openFlight(kind)
        return op
    }

    private fun FlightOperation.at(position: Position) =
        submit(Sample.Telemetry(TelemetryFrame(position = position, gpsFix = true, satellites = 12)))

    private fun FlightOperation.after(ms: Long) {
        now += ms
        submit(Sample.Heartbeat(now))
    }

    @Test
    fun warnsOnEnteringAZone() {
        val op = operation(Flight.Kind.LIVE, TestData.zone("URVI01"))
        op.at(outside)
        assertTrue(warnings.isEmpty())
        op.at(inside)
        assertEquals(listOf("URVI01"), warnings.map { it.id })
    }

    @Test
    fun repeatsEveryTwentySecondsWhileInside() {
        val op = operation(Flight.Kind.LIVE, TestData.zone("URVI01"))
        op.at(inside)
        // the position keeps coming, otherwise the GPS is stale after 10 s and the warning stops
        repeat(19) { op.after(1000); op.at(inside) }
        assertEquals(1, warnings.size)
        op.after(1000); op.at(inside)
        assertEquals(2, warnings.size)
        repeat(20) { op.after(1000); op.at(inside) }
        assertEquals(3, warnings.size)
    }

    @Test
    fun noRepeatOnceOutside() {
        val op = operation(Flight.Kind.LIVE, TestData.zone("URVI01"))
        op.at(inside)
        op.at(outside)
        repeat(30) { op.after(1000); op.at(outside) }
        assertEquals(1, warnings.size)
    }

    @Test
    fun aBorderCrossedBackAndForthDoesNotRepeatFasterThanTheInterval() {
        val op = operation(Flight.Kind.LIVE, TestData.zone("URVI01"))
        repeat(5) {
            op.at(inside)
            op.after(500)
            op.at(outside)
            op.after(500)
        }
        assertEquals(1, warnings.size)
        repeat(15) { op.after(1000); op.at(outside) }
        op.at(inside)
        assertEquals(2, warnings.size)
    }

    @Test
    fun namesTheStrictestZoneAndWarnsAtOnceOnEnteringAStricterOne() {
        val ctr = TestData.zone("URVI01", halfDeg = 0.1)
        val prohibited = TestData.zone("UP0001", TestData.home.lat + 0.03, TestData.home.lon, halfDeg = 0.01,
            restriction = Zone.Restriction.PROHIBITED)
        val op = operation(Flight.Kind.LIVE, ctr, prohibited)
        op.at(inside)
        op.after(1000)
        op.at(Position(TestData.home.lat + 0.03, TestData.home.lon))
        assertEquals(listOf("URVI01", "UP0001"), warnings.map { it.id })
    }

    @Test
    fun sectorsSideBySideDoNotRepeatFasterThanTheIntervalAndTheRepeatNamesTheCurrentOne() {
        // two control zone sectors, the second north of the first
        val west = TestData.zone("URVI02", halfDeg = 0.01)
        val east = TestData.zone("URVI04", TestData.home.lat + 0.02, TestData.home.lon, halfDeg = 0.01)
        val op = operation(Flight.Kind.LIVE, west, east)
        op.at(inside)
        op.after(1000)
        op.at(Position(TestData.home.lat + 0.02, TestData.home.lon))
        assertEquals(listOf("URVI02"), warnings.map { it.id })
        repeat(19) { op.after(1000); op.at(Position(TestData.home.lat + 0.02, TestData.home.lon)) }
        assertEquals(listOf("URVI02", "URVI04"), warnings.map { it.id })
    }

    @Test
    fun warnsWithinTheSafetyDistanceOfAnAtzOnlyWhenTheyAreShown() {
        val pociunai = crazydude.com.telemetry.manager.AtzList.zones(10).single { it.id == "EYPR" }
        val nearby = Position(pociunai.centre!!.lat + 0.05, pociunai.centre!!.lon)  // about 5.6 km north
        val op = operation(Flight.Kind.LIVE)
        op.at(nearby)
        assertTrue(warnings.isEmpty())
        op.submit(Sample.Atz(listOf(pociunai)))
        assertEquals(listOf("EYPR"), warnings.map { it.id })
        // switched off: no more warnings
        op.submit(Sample.Atz(emptyList()))
        repeat(25) { op.after(1000); op.at(nearby) }
        assertEquals(1, warnings.size)
    }

    @Test
    fun ignoresZonesWithoutRestrictionAndTemporaryZonesNotInForce() {
        val op = operation(
            Flight.Kind.LIVE,
            TestData.zone("FREE", restriction = Zone.Restriction.NO_RESTRICTION),
            TestData.zone("LATER", validFromMs = now + 60_000),
            TestData.zone("OVER", validToMs = now - 1)
        )
        op.at(inside)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun quietForAReplayOrWithoutAFix() {
        operation(Flight.Kind.REPLAY, TestData.zone("URVI01")).at(inside)
        val op = operation(Flight.Kind.LIVE, TestData.zone("URVI01"))
        op.submit(Sample.Telemetry(TelemetryFrame(position = inside, gpsFix = false)))
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun stopsWhenThePositionGrowsStale() {
        val op = operation(Flight.Kind.LIVE, TestData.zone("URVI01"))
        op.at(inside)
        repeat(30) { op.after(1000) }
        assertEquals(1, warnings.size)
    }

    @Test
    fun warnsWhenZonesArriveWithTheDroneAlreadyInside() {
        val op = operation(Flight.Kind.LIVE)
        op.at(inside)
        op.submit(Sample.Zones(listOf(TestData.zone("URVI01")), 0))
        assertEquals(1, warnings.size)
    }
}
