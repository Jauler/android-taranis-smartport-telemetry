package crazydude.com.telemetry.ingestion

import crazydude.com.telemetry.api.HttpStatusException
import crazydude.com.telemetry.api.HttpsTrafficClient
import crazydude.com.telemetry.api.LoginRejectedException
import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Aircraft
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TestData
import crazydude.com.telemetry.operation.TrafficSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TrafficPollerTest {

    private class ManualScheduler : ZoneSource.Scheduler {
        val tasks = ArrayList<Pair<Long, () -> Unit>>()
        override fun schedule(delayMs: Long, task: () -> Unit): ZoneSource.Cancellable {
            val entry = delayMs to task
            tasks.add(entry)
            return object : ZoneSource.Cancellable {
                override fun cancel() {
                    tasks.remove(entry)
                }
            }
        }
        override fun shutdown() {}
        fun runNext(): Long {
            val next = tasks.removeAt(0)
            next.second()
            return next.first
        }
    }

    private val scheduler = ManualScheduler()
    private val samples = ArrayList<Sample>()
    private var pilot: Position? = TestData.home
    private val poller = TrafficPoller(TrafficSource.HTTPS, { 10_000 }, { pilot }, { samples.add(it) }, {}, scheduler)
    private val one = listOf(TestData.aircraft(1))

    private fun delaysOf(times: Int, failure: Exception): List<Long> {
        poller.start { throw failure }
        return (0 until times).map { scheduler.runNext() }
    }

    @Test
    fun pollsEveryInterval() {
        poller.start { one }
        assertEquals(10_000L, scheduler.runNext())
        assertEquals(10_000L, scheduler.runNext())
        assertEquals(
            listOf(Sample.TrafficFeed(TrafficSource.HTTPS, true), Sample.Traffic(TrafficSource.HTTPS, one), Sample.Traffic(TrafficSource.HTTPS, one)),
            samples
        )
    }

    @Test
    fun aFailureHandsOverNothingAndIsKept() {
        poller.start { throw IOException("offline") }
        scheduler.runNext()
        assertEquals(1, samples.size)
        assertEquals("offline", poller.error)
    }

    @Test
    fun waitsLongerAfterServerErrorsButNotWithoutANetwork() {
        assertEquals(listOf(10_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), delaysOf(6, HttpStatusException(500, "x")))
        assertEquals(listOf(10_000L, 10_000L, 10_000L), delaysOf(3, IOException("offline")))
    }

    @Test
    fun aRefusedLoginEndsThePolling() {
        poller.start { throw LoginRejectedException("INVALID") }
        scheduler.runNext()
        assertTrue(scheduler.tasks.isEmpty())
        assertTrue(poller.rejected)
        assertTrue(poller.running)  // on, but bringing nothing: it goes stale and is warned of
        poller.start { one }
        assertFalse(poller.rejected)
        assertNull(poller.error)
        assertEquals(1, scheduler.tasks.size)
    }

    @Test
    fun withoutThePilotNothingIsAsked() {
        pilot = null
        poller.start { throw AssertionError("asked") }
        scheduler.runNext()
        assertEquals("phone location not available", poller.error)
        assertEquals(1, scheduler.tasks.size)
    }

    @Test
    fun aFetchStoppedMeanwhileIsNotHandedOver() {
        poller.start {
            poller.stop()
            one
        }
        scheduler.runNext()
        assertEquals(Sample.TrafficFeed(TrafficSource.HTTPS, false), samples.last())
        assertTrue(scheduler.tasks.isEmpty())
        poller.stop()
        assertEquals(2, samples.size)
    }

    @Test
    fun theSampleAsAircraft() {
        val traffic = HttpsTrafficClient.parse(javaClass.getResource("/traffic/https_sample.json")!!.readText())
        assertEquals(35, HttpsTrafficSource.toAircraft(traffic, 15000).size)
        val low = HttpsTrafficSource.toAircraft(traffic, 3000)
        assertEquals(
            setOf("WZZ9327", "KLM75C", "LOT6RT", "LOT5TA", "LOT1004", "SPPMT", "FYL82AC"), low.map { it.callsign }.toSet()
        )
        val a: Aircraft = low.first { it.callsign == "SPPMT" }
        assertEquals("https:48BD92", a.id)
        assertEquals(313, a.altMeters)
        assertEquals(115, a.speedKmh)  // 32 m/s
        assertEquals(358, a.track)
        assertEquals("MOTORPLANE", a.aircraftType)
        assertEquals(setOf(TrafficSource.HTTPS), a.sources)
    }

    @Test
    fun anUnknownAltitudeIsNotAboveTheCeilingAndADuplicateIsShownOnce() {
        fun t(time: Long, altitude: Double?, status: String? = null) =
            HttpsTrafficClient.Traffic("A", null, time, 1.0, 2.0, altitude, null, null, null, null, status, null)
        val a = HttpsTrafficSource.toAircraft(listOf(t(1, 100.0), t(2, null), t(3, 100.0, "GROUNDED")), 3000).single()
        assertNull(a.altMeters)
        assertNull(a.speedKmh)
        assertEquals(2L, a.fixTimeS)
    }
}
