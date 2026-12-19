package crazydude.com.telemetry.vectoring

import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.vectoring.Local.p
import crazydude.com.telemetry.vectoring.Local.plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class RouteTrackerTest {

    /** Flies a simulated aircraft along a plan: fixes at a steady interval, a heartbeat every second. */
    private class Sim(plan: List<Position>, settings: VectoringSettings = VectoringSettings()) {
        val tracker = RouteTracker("plan", "Test plan", RouteGeometry.of(plan)!!, settings)
        var now = 0L
        var east = 0.0
        var north = 0.0
        val cues = ArrayList<Pair<Long, VectorCue>>()
        private var nextTick = 1000L

        fun arm(armed: Boolean = true) = record(tracker.armed(armed, now))

        /** The time goes on, with a heartbeat every second. */
        fun pass(ms: Long) {
            val until = now + ms
            while (nextTick <= until) {
                now = nextTick
                record(tracker.tick(now))
                nextTick += 1000
            }
            now = until
        }

        fun fix(heading: Double? = null) = record(tracker.fix(p(east, north), now, heading?.toFloat()))

        fun at(east: Double, north: Double) {
            this.east = east
            this.north = north
        }

        /** Flies to the point at [speed], with a fix every [intervalMs]; the heading is the way it moves (no magnetometer). */
        fun fly(toEast: Double, toNorth: Double, speed: Double = 25.0, intervalMs: Long = 2000) {
            val heading = (Math.toDegrees(atan2(toEast - east, toNorth - north)) + 360) % 360
            val step = speed * intervalMs / 1000.0
            while (hypot(toEast - east, toNorth - north) > 1e-6) {
                val left = hypot(toEast - east, toNorth - north)
                val f = minOf(1.0, step / left)
                east += (toEast - east) * f
                north += (toNorth - north) * f
                pass(intervalMs)
                fix(heading)
            }
        }

        private fun record(list: List<VectorCue>) = list.forEach { cues.add(now to it) }

        fun take(): List<VectorCue> = cues.map { it.second }.also { cues.clear() }
        inline fun <reified T : VectorCue> of(): List<T> = cues.map { it.second }.filterIsInstance<T>()
    }

    private val north5km = plan(0.0 to 0.0, 0.0 to 5000.0)

    @Test
    fun silentUntilTheAircraftReportsArmed() {
        val sim = Sim(north5km)
        sim.fly(0.0, 200.0)
        sim.pass(60_000)
        assertTrue(sim.take().isEmpty())
        assertEquals(RouteTracker.State.DISARMED, sim.tracker.state)
        sim.fix()
        sim.arm()
        assertEquals(listOf(VectorCue.Armed("Test plan"), VectorCue.Heading(360, null)), sim.take())
        assertEquals(RouteTracker.State.FOLLOWING, sim.tracker.state)
        assertTrue(sim.tracker.forward)
    }

    @Test
    fun armedWithoutAPositionHasNoPositionUntilTheFirstFix() {
        val sim = Sim(north5km)
        sim.arm()
        assertEquals(listOf(VectorCue.Armed("Test plan"), VectorCue.NoPosition), sim.take())
        assertEquals(RouteTracker.State.NO_POSITION, sim.tracker.state)
        sim.pass(5000)
        sim.fix()
        assertEquals(listOf(VectorCue.Heading(360, null)), sim.take())
        assertEquals(RouteTracker.State.FOLLOWING, sim.tracker.state)
    }

    @Test
    fun aFixOlderThanTheNoPositionTimeIsNoPosition() {
        val sim = Sim(north5km)
        sim.fix()
        sim.pass(35_000)
        sim.arm()
        assertEquals(RouteTracker.State.NO_POSITION, sim.tracker.state)
    }

    @Test
    fun disarmedIsSilentAndArmingAgainStartsForward() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.fly(0.0, 3000.0)
        sim.fly(0.0, 2000.0)
        assertTrue(!sim.tracker.forward)
        sim.arm(false)
        sim.take()
        sim.fly(0.0, 1000.0)
        sim.pass(120_000)
        assertTrue(sim.take().isEmpty())
        sim.arm()
        assertTrue(sim.tracker.forward)
        assertEquals(VectorCue.Armed("Test plan"), sim.take().first())
    }

    @Test
    fun theReassuranceSaysTheHeadingSoItIsNotRepeatedRightAfter() {
        // flying alongside the line, 120 m off it: 22° off the target, so the heading is repeated every 2 fixes
        val sim = Sim(north5km)
        sim.at(120.0, 0.0)
        sim.fix(0.0)
        sim.arm()
        repeat(10) {
            sim.pass(20_000)
            sim.north += 500
            sim.fix(0.0)
        }
        assertTrue(sim.of<VectorCue.Reassurance>().isNotEmpty())
        sim.cues.zipWithNext().forEach { (a, b) ->
            val (t1, first) = a
            val (t2, second) = b
            if (first is VectorCue.Reassurance && second is VectorCue.Heading) {
                // repeated 2 fixes later is the nag; at the very next fix it is the same thing said twice
                assertTrue("the heading said again ${(t2 - t1) / 1000} s after the reassurance",
                    second.headingDeg != first.headingDeg || t2 - t1 >= 20_000)
            }
        }
    }

    @Test
    fun onTheLineOnlyTheReassuranceIsSaid() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.take()
        sim.fly(0.0, 2000.0)  // 80 s
        val cues = sim.take()
        assertTrue(cues.all { it is VectorCue.Reassurance })
        assertEquals(2, cues.size)
        val first = cues.first() as VectorCue.Reassurance
        assertEquals(360, first.headingDeg)
        assertNull(first.offLineM)
    }

    @Test
    fun offTheLineTheHeadingLeadsBackToIt() {
        val sim = Sim(north5km)
        sim.at(100.0, 1000.0)
        sim.fix(0.0)
        sim.arm()
        // atan(100 / 600) = 9.5 degrees toward the line
        assertEquals(350, sim.tracker.guidance!!.headingDeg)
        assertEquals(VectorCue.Heading(350, null), sim.take().last())
    }

    @Test
    fun farFromTheLineTheHeadingLeadsAlmostStraightToItAndTellsTheDistance() {
        val sim = Sim(north5km)
        sim.at(3000.0, 1000.0)
        sim.fix()
        sim.arm()
        // atan(3000 / 600) = 79 degrees toward the line
        val cue = sim.take().last() as VectorCue.Heading
        assertEquals(280, cue.headingDeg)
        assertEquals(3000.0, cue.offLineM!!.toDouble(), 10.0)
    }

    @Test
    fun aDriftIsCorrectedOnceTheTargetMovesTenDegrees() {
        // no reassurance in between: it would tell the heading
        val sim = Sim(north5km, VectoringSettings(reassuranceMs = 120_000))
        sim.fix()
        sim.arm()
        sim.take()
        // drifting east little by little: 60 m off is atan(60 / 600) = 6 degrees
        sim.fly(30.0, 300.0)
        assertTrue(sim.take().isEmpty())
        sim.fly(60.0, 600.0)
        assertTrue(sim.take().isEmpty())
        // 10 degrees at 106 m off
        sim.fly(120.0, 1200.0)
        val cue = sim.take().filterIsInstance<VectorCue.Heading>().single()
        assertTrue(cue.headingDeg in 345..350)
    }

    @Test
    fun theHeadingIsToldAgainWhenTheAircraftKeepsFlyingAnother() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.take()
        sim.pass(2000); sim.north += 50; sim.fix(30.0)
        assertTrue(sim.take().isEmpty())
        sim.pass(2000); sim.north += 50; sim.fix(30.0)
        assertEquals(listOf(VectorCue.Heading(360, null)), sim.take())
    }

    @Test
    fun headingsAreNotToldMoreOftenThanEveryFourSeconds() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.take()
        sim.pass(1000); sim.at(200.0, 50.0); sim.fix(0.0)
        sim.pass(1000); sim.at(-200.0, 100.0); sim.fix(0.0)
        sim.pass(1000); sim.at(200.0, 150.0); sim.fix(0.0)
        assertTrue(sim.take().isEmpty())
        sim.pass(1000); sim.at(-200.0, 200.0); sim.fix(0.0)
        assertEquals(1, sim.take().filterIsInstance<VectorCue.Heading>().size)
    }

    @Test
    fun turningBackIsConfirmedAfterTheReversalTimeAndDistance() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.fly(0.0, 2000.0)
        sim.take()
        val turnedAt = sim.now
        sim.fly(0.0, 1000.0)
        val returning = sim.cues.first { it.second is VectorCue.Returning }
        // 50 m a fix: 150 m after 3 fixes, 10 s after 5
        assertEquals(10_000L, returning.first - turnedAt)
        assertEquals(1750.0, (returning.second as VectorCue.Returning).leftM.toDouble(), 10.0)
        assertTrue(!sim.tracker.forward)
        // until then the guidance carried on forward
        val before = sim.cues.filter { it.first < returning.first }.map { it.second }
        assertTrue(before.filterIsInstance<VectorCue.Heading>().all { it.headingDeg == 180 || it.headingDeg == 360 })
        // and leads back since
        assertEquals(180, sim.tracker.guidance!!.headingDeg)
    }

    @Test
    fun goingForwardAgainIsResuming() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.fly(0.0, 2000.0)
        sim.fly(0.0, 1500.0)
        sim.take()
        sim.fly(0.0, 2500.0)
        assertEquals(1, sim.of<VectorCue.Resuming>().size)
        assertTrue(sim.tracker.forward)
    }

    @Test
    fun aShortTurnDoesNotChangeTheDirection() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.fly(0.0, 2000.0)
        sim.fly(0.0, 1900.0)  // 100 m back: less than the reversal distance
        sim.fly(0.0, 3000.0)
        assertTrue(sim.of<VectorCue.Returning>().isEmpty())
        assertTrue(sim.tracker.forward)
    }

    @Test
    fun aSmallOrbitDoesNotChangeTheDirection() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.fly(0.0, 2000.0)
        // three orbits of 50 m radius around a point on the line
        val steps = 36
        repeat(3 * steps) { i ->
            val a = 2 * Math.PI * (i + 1) / steps
            sim.at(50.0 * sin(a), 2000.0 - 50.0 + 50.0 * cos(a))
            sim.pass(1000)
            sim.fix()
        }
        assertTrue(sim.of<VectorCue.Returning>().isEmpty())
        assertTrue(sim.tracker.forward)
    }

    @Test
    fun driftingBackSlowlyDoesNotChangeTheDirection() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.fly(0.0, 2000.0)
        // into a strong headwind, 2 m/s backward, a fix every 2.7 s: 5.4 m a fix
        sim.fly(0.0, 1800.0, speed = 2.0, intervalMs = 2700)
        assertTrue(sim.of<VectorCue.Returning>().isEmpty())
    }

    @Test
    fun theEndOfTheRouteIsAnnouncedOnceAndTurningBackThereReturns() {
        val sim = Sim(plan(0.0 to 0.0, 0.0 to 2000.0))
        sim.fix()
        sim.arm()
        sim.take()
        // the pushed point reaches the end 600 m before it
        sim.fly(0.0, 1300.0)
        assertTrue(sim.of<VectorCue.RouteComplete>().isEmpty())
        sim.fly(0.0, 1450.0)
        assertEquals(1, sim.of<VectorCue.RouteComplete>().size)
        // past the end and circling over it
        sim.fly(0.0, 2100.0)
        sim.fly(100.0, 2000.0)
        sim.fly(0.0, 2050.0)
        assertEquals(1, sim.of<VectorCue.RouteComplete>().size)
        assertTrue(sim.tracker.forward)
        // flying back along the line
        sim.fly(0.0, 1000.0)
        assertEquals(1, sim.of<VectorCue.Returning>().size)
        sim.fly(0.0, 200.0)
        assertEquals(1, sim.of<VectorCue.RouteStart>().size)
    }

    @Test
    fun noPositionIsToldOnceAndTheHeadingAgainWithTheNextFix() {
        val sim = Sim(north5km, VectoringSettings(reassuranceMs = 120_000))
        sim.fix()
        sim.arm()
        sim.fly(0.0, 500.0)
        sim.take()
        sim.pass(29_000)
        assertTrue(sim.take().isEmpty())
        sim.pass(1000)
        assertEquals(listOf(VectorCue.NoPosition), sim.take())
        assertEquals(RouteTracker.State.NO_POSITION, sim.tracker.state)
        sim.pass(60_000)
        assertTrue(sim.take().isEmpty())
        sim.north += 500
        sim.fix()
        assertEquals(listOf(VectorCue.Heading(360, null)), sim.take())
        assertEquals(RouteTracker.State.FOLLOWING, sim.tracker.state)
    }

    @Test
    fun standingStillIsAPosition() {
        val sim = Sim(north5km)
        sim.fix()
        // on the ground for a minute: the same position reported every 3 s
        repeat(20) { sim.pass(3000); sim.tracker.positionReport(sim.now) }
        sim.arm()
        assertEquals(listOf(VectorCue.Armed("Test plan"), VectorCue.Heading(360, null)), sim.take())
        // hovering
        repeat(20) { sim.pass(3000); sim.tracker.positionReport(sim.now).forEach { sim.cues.add(sim.now to it) } }
        assertTrue(sim.of<VectorCue.NoPosition>().isEmpty())
        assertEquals(RouteTracker.State.FOLLOWING, sim.tracker.state)
    }

    @Test
    fun aPositionReportedAgainEndsNoPosition() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.take()
        sim.pass(35_000)
        assertEquals(listOf(VectorCue.NoPosition), sim.take())
        sim.tracker.positionReport(sim.now).forEach { sim.cues.add(sim.now to it) }
        assertEquals(listOf(VectorCue.Heading(360, null)), sim.take())
        assertEquals(RouteTracker.State.FOLLOWING, sim.tracker.state)
        // the heading just said counts as said now: no reassurance right after it
        repeat(10) { sim.pass(1000); sim.tracker.positionReport(sim.now) }
        assertTrue(sim.take().isEmpty())
    }

    @Test
    fun theReassurancePeriodIsASetting() {
        val sim = Sim(north5km, VectoringSettings(reassuranceMs = 10_000))
        sim.fix()
        sim.arm()
        sim.take()
        sim.fly(0.0, 1000.0)  // 40 s
        assertEquals(4, sim.of<VectorCue.Reassurance>().size)
    }

    @Test
    fun noReassuranceWhileOtherCuesKeepComing() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.take()
        // weaving: a new heading every few fixes
        repeat(10) { i ->
            sim.fly(if (i % 2 == 0) 200.0 else -200.0, 300.0 * (i + 1))
        }
        assertTrue(sim.of<VectorCue.Heading>().size >= 8)
        assertTrue(sim.of<VectorCue.Reassurance>().isEmpty())
    }

    @Test
    fun movementAcrossAGapIsNoEvidence() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.fly(0.0, 2000.0)
        sim.take()
        // fixes lost for 12 s, in which it went 300 m back
        sim.pass(12_000)
        sim.north -= 300
        sim.fix(0.0)
        sim.fly(0.0, 2500.0)
        assertTrue(sim.of<VectorCue.Returning>().isEmpty())
    }

    @Test
    fun afterALongGpsGapAPartOfTheLineFarOutsideTheWindowIsTaken() {
        val sim = Sim(north5km)
        sim.fix()
        sim.arm()
        sim.fly(0.0, 500.0)
        sim.take()
        // 4 s without a fix, yet 3 km farther: no aircraft is that fast, but a bad fix could say so
        sim.pass(4000)
        sim.at(0.0, 3500.0)
        sim.fix(0.0)
        assertEquals(3500.0, sim.tracker.guidance!!.s, 5.0)
        assertEquals(0.0, sim.tracker.guidance!!.offLineM, 5.0)
        assertTrue(sim.tracker.forward)
    }

    @Test
    fun withinTheJumpMarginTheWindowKeepsThePartOfTheLine() {
        // 2 km north and back on a parallel path 300 m to the east
        val sim = Sim(plan(0.0 to 0.0, 0.0 to 2000.0, 300.0 to 2000.0, 300.0 to 0.0))
        sim.fix()
        sim.arm()
        sim.fly(0.0, 1000.0)
        // drifting toward the way back, but still on the outbound part of the line
        sim.fly(200.0, 1200.0)
        assertTrue(sim.tracker.guidance!!.s < 2000.0)
    }

    @Test
    fun anOutAndBackOnOnePathIsFlownForwardAllTheWay() {
        val sim = Sim(plan(0.0 to 0.0, 0.0 to 2000.0, 0.0 to 0.0))
        sim.fix()
        sim.arm()
        sim.fly(0.0, 2000.0)
        sim.fly(0.0, 200.0)
        assertTrue(sim.of<VectorCue.Returning>().isEmpty())
        assertTrue(sim.tracker.forward)
        assertEquals(3800.0, sim.tracker.guidance!!.s, 10.0)
        assertEquals(180, sim.tracker.guidance!!.headingDeg)
    }

    @Test
    fun aLoopEndingWhereItStartsIsFlownForwardAllTheWay() {
        val sim = Sim(plan(0.0 to 0.0, 0.0 to 1000.0, 1000.0 to 1000.0, 1000.0 to 0.0, 0.0 to 0.0))
        sim.fix()
        sim.arm()
        sim.fly(0.0, 1000.0)
        sim.fly(1000.0, 1000.0)
        sim.fly(1000.0, 0.0)
        sim.fly(0.0, 0.0)
        assertTrue(sim.of<VectorCue.Returning>().isEmpty())
        assertEquals(1, sim.of<VectorCue.RouteComplete>().size)
    }

    @Test
    fun aFigureEightKeepsItsBranchAtTheCrossing() {
        // east, north, then back south-west across the first leg at (0, 0)
        val sim = Sim(plan(-1000.0 to 0.0, 1000.0 to 0.0, 1000.0 to 1000.0, -1000.0 to -1000.0))
        sim.at(-1000.0, 0.0)
        sim.fix()
        sim.arm()
        sim.fly(1000.0, 0.0)
        sim.fly(1000.0, 1000.0)
        sim.fly(0.0, 0.0)
        sim.fly(-500.0, -500.0)
        assertTrue(sim.of<VectorCue.Returning>().isEmpty())
        assertTrue(sim.tracker.guidance!!.s > 3000.0)
        assertTrue(sim.tracker.forward)
    }

    @Test
    fun anLShapeIsFollowedRoundTheCorner() {
        val sim = Sim(plan(0.0 to 0.0, 0.0 to 2000.0, 2000.0 to 2000.0))
        sim.fix()
        sim.arm()
        sim.fly(0.0, 1500.0)
        sim.take()
        // the target goes round the corner first: the heading turns before the corner
        sim.fly(0.0, 1900.0)
        assertTrue(sim.of<VectorCue.Heading>().isNotEmpty())
        sim.fly(1000.0, 2000.0)
        assertEquals(90, sim.tracker.guidance!!.headingDeg)
        assertTrue(sim.tracker.forward)
    }

    @Test
    fun headingsAreRoundedToFiveWithNorthAs360() {
        assertEquals(360, RouteTracker.roundHeading(0.0))
        assertEquals(360, RouteTracker.roundHeading(358.0))
        assertEquals(5, RouteTracker.roundHeading(3.0))
        assertEquals(45, RouteTracker.roundHeading(44.9))
        assertEquals(10.0, RouteTracker.angle(355.0, 5.0), 1e-9)
        assertEquals(180.0, RouteTracker.angle(90.0, 270.0), 1e-9)
    }
}
