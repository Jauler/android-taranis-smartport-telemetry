package crazydude.com.telemetry.operation.monitors

import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.Flight
import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TestData
import crazydude.com.telemetry.operation.TrafficSource
import crazydude.com.telemetry.operation.TrafficSource.FR24
import crazydude.com.telemetry.operation.TrafficSource.HTTPS
import crazydude.com.telemetry.operation.processors.TrafficProcessor
import crazydude.com.telemetry.output.Alerts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/** The monitor with the processor which finds the stale feeds. */
class TrafficFreshnessMonitorTest {

    private var now = 0L
    private val said = ArrayList<String>()
    private val op = FlightOperation(listOf(TrafficProcessor { 60_000 }), listOf(TrafficFreshnessMonitor())) { now }.also { op ->
        op.subscribeEvents(Executor { it.run() }) {
            when (it) {
                is Event.TrafficLost -> said.add("${now / 1000} ${Alerts.trafficLost(it)}${if (it.inFlight) " aloud" else ""}")
                is Event.TrafficRestored -> said.add("${now / 1000} ${Alerts.trafficRestored(it)}${if (it.inFlight) " aloud" else ""}")
            }
        }
    }

    private fun on(source: TrafficSource) = op.submit(Sample.TrafficFeed(source, true))
    private fun off(source: TrafficSource) = op.submit(Sample.TrafficFeed(source, false))
    private fun fetched(source: TrafficSource) = op.submit(Sample.Traffic(source, listOf(TestData.aircraft(source.ordinal))))
    private fun shown() = op.read { _, e -> e.traffic }

    /** A heartbeat every second until [s]. */
    private fun until(s: Int, feeding: TrafficSource? = null) {
        while (now < s * 1000L) {
            now += 1000
            if (feeding != null && now % 10_000 == 0L) fetched(feeding)
            op.submit(Sample.Heartbeat(now))
        }
    }

    @Test
    fun theAircraftStayUntilTheDataIsStale() {
        on(FR24)
        fetched(FR24)
        val list = shown()
        until(59)
        assertSame(list, shown())
        assertTrue(said.isEmpty())
        until(200)
        assertTrue(shown().isEmpty())
        assertEquals(listOf("60 Traffic data lost, FlightRadar24"), said)  // without a flight: once
        fetched(FR24)
        assertEquals(1, shown().size)
        assertEquals("200 Traffic data restored", said.last())
        until(210)
        assertEquals(2, said.size)
    }

    @Test
    fun repeatsEveryTwoMinutesInFlight() {
        on(HTTPS)
        op.openFlight(Flight.Kind.LIVE)
        until(310)
        assertEquals(
            listOf(60, 180, 300).map { "$it Traffic data lost, HTTPS source aloud" }, said
        )
        fetched(HTTPS)
        assertEquals("310 Traffic data restored aloud", said.last())
    }

    @Test
    fun aFlightBegunWithoutDataIsWarnedAtOnceButNotAReplay() {
        on(FR24)
        until(100)
        op.openFlight(Flight.Kind.REPLAY)
        until(110)
        assertEquals(1, said.size)
        op.openFlight(Flight.Kind.LIVE)
        until(111)
        assertEquals("111 Traffic data lost, FlightRadar24 aloud", said.last())
    }

    @Test
    fun oneSourceThenBothThenBackOneByOne() {
        on(FR24)
        on(HTTPS)
        op.openFlight(Flight.Kind.LIVE)
        until(70, feeding = FR24)
        assertEquals(1, shown().size)
        until(130)
        fetched(HTTPS)
        until(131)
        fetched(FR24)
        assertEquals(
            listOf(
                "60 Traffic data lost, HTTPS source aloud", "130 Traffic data lost aloud",
                "130 Traffic data restored, HTTPS source aloud", "131 Traffic data restored aloud"
            ), said
        )
    }

    @Test
    fun switchingOffIsNoLossAndStartingAnewNoRestoration() {
        on(FR24)
        until(61)
        off(FR24)
        until(100)
        on(FR24)
        until(159)
        assertEquals(1, said.size)
        on(FR24)  // settings changed: another minute
        until(200)
        assertEquals(1, said.size)
        until(219)
        assertEquals("219 Traffic data lost, FlightRadar24", said.last())
        on(FR24)
        until(225)
        assertEquals(2, said.size)
    }

    @Test
    fun noAircraftIsDataToo() {
        on(FR24)
        until(50)
        op.submit(Sample.Traffic(FR24, emptyList()))
        until(100)
        assertTrue(said.isEmpty())
    }

    @Test
    fun aFetchOfASourceSwitchedOffIsIgnored() {
        fetched(FR24)
        assertTrue(shown().isEmpty())
    }

    @Test
    fun theLimitFollowsASlowPollInterval() {
        assertEquals(60_000L, TrafficProcessor.staleAfterMs(5))
        assertEquals(180_000L, TrafficProcessor.staleAfterMs(60))
    }
}
