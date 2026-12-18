package crazydude.com.telemetry.operation.monitors

import crazydude.com.telemetry.manager.FlightPlanManager
import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.Flight
import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.FlyMode
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.Sensor
import crazydude.com.telemetry.protocol.decoder.DataDecoder
import crazydude.com.telemetry.vectoring.RouteGeometry
import crazydude.com.telemetry.vectoring.RouteTracker
import crazydude.com.telemetry.vectoring.VectorCue
import crazydude.com.telemetry.vectoring.VectoringConfig
import crazydude.com.telemetry.vectoring.VectoringView

/**
 * Guides the pilot along the active flight plan (see doc/vectoring.md): feeds a [RouteTracker]
 * every new track point with its time, the armed state from every flight mode report, and the
 * time at every pass, and raises what it says as [Event.Vector]. It keeps the guidance in
 * [Flight.vectoring] for the map.
 *
 * A position reported again, the same as before, is not a new track point, but tells the
 * aircraft still has a position (it stands still).
 *
 * Only while vectoring is on, a plan is active and the flight is live. A change of the active
 * plan takes effect while the aircraft reports it is disarmed: an armed tracker keeps its plan.
 * Failsafe alone does not tell whether the aircraft is armed, and is not taken as a report.
 *
 * The guidance tells the line of sight from the terrain readouts ([Flight.terrain]), if they
 * came lately: they follow every position and altitude, so an older one is of no use.
 */
class VectoringMonitor : FlightOperation.Monitor {

    private var tracker: RouteTracker? = null
    /** The plan the tracker was made of, to tell a change of its waypoints. */
    private var plan: FlightPlanManager.FlightPlan? = null
    /** The track points given to the tracker; reset with the track. */
    private var fedPoints = 0
    private var fedResets = -1

    override fun check(pass: FlightOperation.Pass) {
        when (pass.sample) {
            is Sample.Telemetry, is Sample.Heartbeat, is Sample.Vectoring, is Sample.FlightPlans -> {}
            else -> return
        }
        val flight = pass.flight ?: return
        val config = pass.environment.vectoring
        if (!config.enabled || flight.kind != Flight.Kind.LIVE) {
            drop(flight)
            return
        }
        val now = pass.nowMs
        val cues = ArrayList<VectorCue>()
        val wanted = pass.environment.flightPlans.firstOrNull { it.id == config.planId }
        select(wanted, config, flight, now, cues)?.let { t ->
            t.settings = config.settings
            feed(t, flight, cues)
            val sample = pass.sample
            if (sample is Sample.Telemetry) {
                // the same position again is a position all the same
                if (sample.frame.position != null && flight.values.gpsFix) cues += t.positionReport(now)
                sample.frame.flyMode?.let { mode -> armedReport(mode)?.let { cues += t.armed(it, now) } }
            }
            cues += t.tick(now)
        }
        // disarmed just now: a change of the plan is taken at once
        val current = select(wanted, config, flight, now, cues)
        flight.vectoring = if (current != null) view(current) else VectoringView(VectoringView.Status.NO_PLAN)
        if (cues.isEmpty()) return
        val los = lineOfSight(flight, now)
        cues.forEach { pass.emit(Event.Vector(withLineOfSight(it, los))) }
    }

    /** The lowest altitude with a radio line of sight, rounded up; null if not known now. */
    private fun lineOfSight(flight: Flight, now: Long): Int? {
        val altitude = flight.terrain?.minLosAltitude ?: return null
        if (altitude.isNaN() || flight.terrainArrivalMs == Long.MIN_VALUE || now - flight.terrainArrivalMs > TERRAIN_FRESH_MS) return null
        return Math.ceil(altitude.toDouble()).toInt()
    }

    private fun withLineOfSight(cue: VectorCue, los: Int?): VectorCue = when (cue) {
        is VectorCue.Heading -> cue.copy(losAltitudeM = los)
        is VectorCue.Reassurance -> cue.copy(losAltitudeM = los)
        else -> cue
    }

    /** The tracker to guide with: a new one for another plan (or none), but only while disarmed. */
    private fun select(wanted: FlightPlanManager.FlightPlan?, config: VectoringConfig, flight: Flight, now: Long, cues: MutableList<VectorCue>): RouteTracker? {
        val current = tracker
        if (current != null && current.state != RouteTracker.State.DISARMED) return current
        if (wanted == plan) return current
        val made = wanted?.let { p -> RouteGeometry.of(p.waypoints)?.let { RouteTracker(p.id, p.name, it, config.settings) } }
        tracker = made
        plan = if (made != null) wanted else null
        if (made != null) {
            // what the tracker must know already: the latest fix, and whether the aircraft is armed
            fedResets = flight.trackResets
            fedPoints = maxOf(0, flight.track.size - 1)
            feed(made, flight, cues)
            val reportedMs = flight.lastArrival[Sensor.GPS.ordinal]
            if (flight.values.gpsFix && flight.values.position != null && reportedMs != Long.MIN_VALUE) made.positionReport(reportedMs)
            flight.values.flyMode?.let { mode -> armedReport(mode)?.let { cues += made.armed(it, now) } }
        }
        return made
    }

    /** The track points not given to the tracker yet. */
    private fun feed(tracker: RouteTracker, flight: Flight, cues: MutableList<VectorCue>) {
        if (flight.trackResets != fedResets) {
            fedResets = flight.trackResets
            fedPoints = 0
        }
        val heading = flight.values.heading
        while (fedPoints < flight.track.size) {
            cues += tracker.fix(flight.track[fedPoints], flight.trackTimesMs[fedPoints], heading)
            fedPoints++
        }
    }

    private fun armedReport(mode: FlyMode): Boolean? =
        if (mode.armed && mode.mode1 == DataDecoder.Companion.FlyMode.FAILSAFE) null else mode.armed

    private fun view(tracker: RouteTracker): VectoringView {
        val status = when (tracker.state) {
            RouteTracker.State.DISARMED -> VectoringView.Status.DISARMED
            RouteTracker.State.NO_POSITION -> VectoringView.Status.NO_POSITION
            RouteTracker.State.FOLLOWING -> VectoringView.Status.FOLLOWING
        }
        val g = if (status == VectoringView.Status.FOLLOWING) tracker.guidance else null
        return VectoringView(status, tracker.planId, tracker.planName, tracker.forward, g?.headingDeg, g?.leftM?.toInt(), g?.target)
    }

    private fun drop(flight: Flight) {
        tracker = null
        plan = null
        flight.vectoring = null
    }

    override fun onFlightChanged() {
        tracker = null
        plan = null
        fedPoints = 0
        fedResets = -1
    }

    companion object {
        /** A terrain readout older than this is not told: positions come up to about 10 s apart. */
        const val TERRAIN_FRESH_MS = 15_000L
    }
}
