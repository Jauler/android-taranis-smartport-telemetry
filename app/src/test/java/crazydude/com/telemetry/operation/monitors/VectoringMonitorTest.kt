package crazydude.com.telemetry.operation.monitors

import crazydude.com.telemetry.manager.FlightPlanManager
import crazydude.com.telemetry.manager.TerrainMonitor
import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.Flight
import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.FlyMode
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TelemetryFrame
import crazydude.com.telemetry.operation.processors.FreshnessProcessor
import crazydude.com.telemetry.operation.processors.TrackProcessor
import crazydude.com.telemetry.protocol.decoder.DataDecoder
import crazydude.com.telemetry.vectoring.Local.p
import crazydude.com.telemetry.vectoring.Local.plan
import crazydude.com.telemetry.vectoring.VectorCue
import crazydude.com.telemetry.vectoring.VectoringConfig
import crazydude.com.telemetry.vectoring.VectoringView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class VectoringMonitorTest {

    private var now = 100_000L
    private val cues = ArrayList<VectorCue>()
    private val north = FlightPlanManager.FlightPlan("north", "North", plan(0.0 to 0.0, 0.0 to 5000.0), 0)
    private val east = FlightPlanManager.FlightPlan("east", "East", plan(0.0 to 0.0, 5000.0 to 0.0), 0)

    private fun operation(kind: Flight.Kind = Flight.Kind.LIVE, config: VectoringConfig = VectoringConfig(true, "north")): FlightOperation {
        val op = FlightOperation(listOf(TrackProcessor(), FreshnessProcessor()), listOf(VectoringMonitor())) { now }
        op.subscribeEvents(Executor { it.run() }) { if (it is Event.Vector) cues.add(it.cue) }
        op.submit(Sample.FlightPlans(listOf(north, east)))
        op.submit(Sample.Vectoring(config))
        op.openFlight(kind)
        return op
    }

    private fun FlightOperation.at(position: Position) =
        submit(Sample.Telemetry(TelemetryFrame(position = position, gpsFix = true, satellites = 12)))

    private fun FlightOperation.mode(armed: Boolean, mode: DataDecoder.Companion.FlyMode = DataDecoder.Companion.FlyMode.ACRO) =
        submit(Sample.Telemetry(TelemetryFrame(flyMode = FlyMode(armed, false, mode, null))))

    private fun FlightOperation.after(ms: Long) {
        now += ms
        submit(Sample.Heartbeat(now))
    }

    private fun FlightOperation.view(): VectoringView? = read { f, _ -> f?.snapshot(0, 0)?.vectoring }

    private fun FlightOperation.lineOfSight(altitude: Float) =
        submit(Sample.Terrain(TerrainMonitor.State(Float.NaN, Float.NaN, altitude, false, false, null, emptyList(), Float.NaN, Float.NaN)))

    @Test
    fun theGuidanceTellsTheLineOfSight() {
        val op = operation()
        op.at(p(0.0, 0.0))
        op.lineOfSight(42.3f)
        op.mode(true)
        assertEquals(listOf(VectorCue.Armed("North"), VectorCue.Heading(360, null, 43)), cues)
        cues.clear()
        // the reassurance too
        repeat(3) { op.after(10_000); op.at(p(0.0, 0.0)); op.lineOfSight(-12.5f) }
        assertEquals(listOf(VectorCue.Reassurance(360, null, 5000, -12)), cues.map { if (it is VectorCue.Reassurance) it.copy(leftM = 5000) else it })
    }

    @Test
    fun anOldOrUnknownLineOfSightIsNotTold() {
        val op = operation()
        op.lineOfSight(42f)
        op.after(16_000)
        op.at(p(0.0, 0.0))
        op.mode(true)
        assertEquals(VectorCue.Heading(360, null, null), cues.last())
        op.mode(false)
        // no terrain data, or no line of sight from it
        op.lineOfSight(Float.NaN)
        cues.clear()
        op.mode(true)
        assertEquals(VectorCue.Heading(360, null, null), cues.last())
    }

    @Test
    fun followsThePlanOnceArmed() {
        val op = operation()
        op.at(p(0.0, 0.0))
        op.mode(false)
        assertEquals(VectoringView.Status.DISARMED, op.view()!!.status)
        op.after(1000)
        assertTrue(cues.isEmpty())
        op.mode(true)
        assertEquals(listOf(VectorCue.Armed("North"), VectorCue.Heading(360, null)), cues)
        val view = op.view()!!
        assertEquals(VectoringView.Status.FOLLOWING, view.status)
        assertEquals(360, view.headingDeg)
        assertEquals(5000.0, view.leftM!!.toDouble(), 10.0)
        assertTrue(view.forward)
    }

    @Test
    fun onTheGroundTheSamePositionIsAPosition() {
        val op = operation()
        op.at(p(0.0, 0.0))
        op.mode(false)
        repeat(10) { op.after(3000); op.at(p(0.0, 0.0)) }
        op.mode(true)
        assertEquals(listOf(VectorCue.Armed("North"), VectorCue.Heading(360, null)), cues)
    }

    @Test
    fun turnedOnWhileStandingStillHasAPosition() {
        val op = operation(config = VectoringConfig(false, "north"))
        op.at(p(0.0, 0.0))
        op.mode(true)
        repeat(10) { op.after(3000); op.at(p(0.0, 0.0)) }
        op.submit(Sample.Vectoring(VectoringConfig(true, "north")))
        assertEquals(listOf(VectorCue.Armed("North"), VectorCue.Heading(360, null)), cues)
    }

    @Test
    fun withoutAFixThereIsNoPosition() {
        val op = operation()
        op.at(p(0.0, 0.0))
        op.mode(true)
        cues.clear()
        // satellites lost: positions without a fix
        repeat(12) { op.after(3000); op.submit(Sample.Telemetry(TelemetryFrame(position = p(0.0, 0.0), gpsFix = false, satellites = 4))) }
        assertEquals(listOf(VectorCue.NoPosition), cues)
    }

    @Test
    fun theTrackTimesAreThePassTimes() {
        val op = operation()
        op.at(p(0.0, 0.0))
        now += 3000
        op.at(p(0.0, 75.0))
        assertEquals(listOf(100_000L, 103_000L), op.read { f, _ -> ArrayList(f!!.trackTimesMs) })
    }

    @Test
    fun failsafeAloneIsNoReport() {
        val op = operation()
        op.at(p(0.0, 0.0))
        op.mode(true, DataDecoder.Companion.FlyMode.FAILSAFE)
        assertTrue(cues.isEmpty())
        op.mode(true)
        cues.clear()
        // failsafe while armed: guidance goes on
        op.mode(true, DataDecoder.Companion.FlyMode.FAILSAFE)
        assertEquals(VectoringView.Status.FOLLOWING, op.view()!!.status)
        // failsafe switch on the ground: disarmed
        op.mode(false, DataDecoder.Companion.FlyMode.FAILSAFE)
        assertEquals(VectoringView.Status.DISARMED, op.view()!!.status)
    }

    @Test
    fun noReportsChangeNothing() {
        val op = operation()
        op.at(p(0.0, 0.0))
        op.mode(true)
        // the link is lost: no frames for a minute
        repeat(3) { op.after(10_000) }
        assertEquals(VectoringView.Status.NO_POSITION, op.view()!!.status)
        repeat(3) { op.after(10_000) }
        assertEquals(listOf(VectorCue.Armed("North"), VectorCue.Heading(360, null), VectorCue.NoPosition), cues)
        // back: the aircraft is still armed
        op.at(p(0.0, 1000.0))
        assertEquals(VectoringView.Status.FOLLOWING, op.view()!!.status)
    }

    @Test
    fun turnedOnWhileArmedStartsAtOnce() {
        val op = operation(config = VectoringConfig(false, "north"))
        op.at(p(0.0, 0.0))
        op.mode(true)
        assertNull(op.view())
        op.submit(Sample.Vectoring(VectoringConfig(true, "north")))
        assertEquals(listOf(VectorCue.Armed("North"), VectorCue.Heading(360, null)), cues)
    }

    @Test
    fun anotherPlanTakesEffectOnlyWhileDisarmed() {
        val op = operation()
        op.at(p(0.0, 0.0))
        op.mode(true)
        op.submit(Sample.Vectoring(VectoringConfig(true, "east")))
        assertEquals("north", op.view()!!.planId)
        op.mode(false)
        assertEquals("east", op.view()!!.planId)
        cues.clear()
        op.mode(true)
        assertEquals(listOf(VectorCue.Armed("East"), VectorCue.Heading(90, null)), cues)
    }

    @Test
    fun withoutAPlanThereIsNoGuidance() {
        val op = operation(config = VectoringConfig(true, null))
        op.at(p(0.0, 0.0))
        op.mode(true)
        assertTrue(cues.isEmpty())
        assertEquals(VectoringView.Status.NO_PLAN, op.view()!!.status)
        // a plan deleted is no plan
        op.submit(Sample.Vectoring(VectoringConfig(true, "gone")))
        assertEquals(VectoringView.Status.NO_PLAN, op.view()!!.status)
    }

    @Test
    fun offOrAReplayIsSilent() {
        val off = operation(config = VectoringConfig(false, "north"))
        off.at(p(0.0, 0.0))
        off.mode(true)
        assertNull(off.view())
        val replay = operation(kind = Flight.Kind.REPLAY)
        replay.at(p(0.0, 0.0))
        replay.mode(true)
        assertNull(replay.view())
        assertTrue(cues.isEmpty())
    }

    @Test
    fun turnedOffWhileFollowingStopsAtOnce() {
        val op = operation()
        op.at(p(0.0, 0.0))
        op.mode(true)
        op.submit(Sample.Vectoring(VectoringConfig(false, "north")))
        cues.clear()
        repeat(60) { op.after(1000) }
        assertTrue(cues.isEmpty())
        assertNull(op.view())
    }
}
