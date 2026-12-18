package crazydude.com.telemetry.vectoring

import crazydude.com.telemetry.maps.Position
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Guides along one flight plan: the state machine of vectoring (see doc/vectoring.md). It is
 * told every fix with the time it came, every armed state the aircraft reports, and the time at
 * every pass, and answers with what to tell the pilot. Plain state, no threads: the caller
 * serializes the calls, and all the times come from one clock.
 *
 * - The heading points at the point of the line a push distance ahead of the aircraft's closest
 *   point on it (pure pursuit), forward or backward according to the direction.
 * - The direction changes when the aircraft keeps moving against it along the line for the
 *   reversal time and distance. Until then guidance carries on in the old direction.
 * - Silent while the aircraft reports that it is disarmed, and from "No position" until the
 *   next fix. Otherwise something is said at least every reassurance period.
 */
class RouteTracker(val planId: String, val planName: String, private val geometry: RouteGeometry, var settings: VectoringSettings) {

    enum class State { DISARMED, FOLLOWING, NO_POSITION }

    /** Where the guidance stands after the last fix. */
    data class Guidance(
        val forward: Boolean,
        /** Along the line from its start, m. */
        val s: Double,
        /** From the line, m. */
        val offLineM: Double,
        /** Along the line to its end in the current direction, m. */
        val leftM: Double,
        /** The heading to fly, 5 to 360 by 5. */
        val headingDeg: Int,
        /** The point the heading points at. */
        val target: Position
    )

    var state = State.DISARMED
        private set
    /** Forward: from the plan's start toward its end. */
    var forward = true
        private set
    /** Null until the first fix after arming. */
    var guidance: Guidance? = null
        private set

    private var lastFix: Position? = null
    private var lastFixMs = 0L
    /** When a position with a GPS fix was last reported, the same one as before or not; null: never. */
    private var lastReportMs: Long? = null
    private var lastHeading: Float? = null
    /** The recent intervals between fixes, ms, for telling a gap. */
    private val intervals = ArrayList<Long>()

    /** The aircraft's place on the line; null: not known (before the first fix after arming). */
    private var s: Double? = null
    private var offLine = 0.0

    /** Moving against the direction since (ms) and how far (m); null: not counting. */
    private var againstSinceMs: Long? = null
    private var againstM = 0.0

    private var endAnnounced = false
    private var lastSpokenHeading: Int? = null
    private var lastHeadingCueMs: Long? = null
    private var offTargetFixes = 0
    /** When anything was last said. */
    private var lastCueMs = 0L

    /** The armed state from a flight mode report: every report, not only changes. */
    fun armed(armed: Boolean, nowMs: Long): List<VectorCue> {
        if (!armed) {
            if (state != State.DISARMED) {
                state = State.DISARMED
                guidance = null
            }
            return emptyList()
        }
        if (state != State.DISARMED) return emptyList()
        forward = true
        s = null
        againstSinceMs = null
        endAnnounced = false
        lastSpokenHeading = null
        lastHeadingCueMs = null
        offTargetFixes = 0
        guidance = null
        lastCueMs = nowMs
        val cues = arrayListOf<VectorCue>(VectorCue.Armed(planName))
        val fix = lastFix
        if (fix != null && hasPosition(nowMs)) {
            state = State.FOLLOWING
            cues += follow(fix, lastFixMs, lastHeading, previousMs = null, gap = false, nowMs = nowMs)
        } else {
            state = State.NO_POSITION
            cues += VectorCue.NoPosition
        }
        return cues
    }

    /** A new fix, which came at [timeMs]; [heading]: the aircraft's latest heading, degrees. */
    fun fix(position: Position, timeMs: Long, heading: Float?): List<VectorCue> {
        val previousMs = if (lastFix != null) lastFixMs else null
        val interval = previousMs?.let { timeMs - it }
        val gap = interval != null && isGap(interval)
        // fixes which come together (several in one read) are no interval
        if (interval != null && interval >= BURST_MS) {
            intervals.add(interval)
            if (intervals.size > INTERVALS_KEPT) intervals.removeAt(0)
        }
        lastFix = position
        lastFixMs = timeMs
        lastReportMs = maxOf(lastReportMs ?: timeMs, timeMs)
        lastHeading = heading
        when (state) {
            State.DISARMED -> return emptyList()
            State.NO_POSITION -> {
                state = State.FOLLOWING
                // the heading is told again, whatever it was before
                lastSpokenHeading = null
                lastHeadingCueMs = null
            }
            State.FOLLOWING -> {}
        }
        return follow(position, timeMs, heading, previousMs, gap)
    }

    /**
     * A position with a GPS fix was reported at [timeMs], though not a new one: the aircraft
     * stands still (or its position is repeated). It has a position all the same.
     */
    fun positionReport(timeMs: Long): List<VectorCue> {
        lastReportMs = maxOf(lastReportMs ?: timeMs, timeMs)
        val fix = lastFix
        if (state != State.NO_POSITION || fix == null) return emptyList()
        state = State.FOLLOWING
        lastSpokenHeading = null
        lastHeadingCueMs = null
        // where it was: no movement, so nothing for the direction
        return follow(fix, lastFixMs, lastHeading, previousMs = lastFixMs, gap = false, nowMs = timeMs)
    }

    private fun hasPosition(nowMs: Long): Boolean = lastReportMs?.let { nowMs - it < settings.noPositionMs } ?: false

    /** The time now, at every pass: no position, and the reassurance. */
    fun tick(nowMs: Long): List<VectorCue> {
        if (state != State.FOLLOWING) return emptyList()
        if (!hasPosition(nowMs)) {
            state = State.NO_POSITION
            lastCueMs = nowMs
            return listOf(VectorCue.NoPosition)
        }
        val g = guidance ?: return emptyList()
        if (nowMs - lastCueMs < settings.reassuranceMs) return emptyList()
        lastCueMs = nowMs
        // it says the heading: not to be said again right after
        lastSpokenHeading = g.headingDeg
        lastHeadingCueMs = nowMs
        offTargetFixes = 0
        return listOf(VectorCue.Reassurance(g.headingDeg, farFromLine(g.offLineM), g.leftM.roundToInt()))
    }

    /** Guidance from a fix that came at [timeMs]; what it says is said at [nowMs]. */
    private fun follow(position: Position, timeMs: Long, heading: Float?, previousMs: Long?, gap: Boolean, nowMs: Long = timeMs): List<VectorCue> {
        val cues = ArrayList<VectorCue>()
        val previousS = s
        val point: RouteGeometry.Point
        val jumped: Boolean
        if (previousS == null || previousMs == null) {
            point = geometry.closest(position, preferStart = previousS == null)
            jumped = true
        } else {
            // the window covers what the aircraft can have flown since the previous fix
            val window = max(settings.windowM, (timeMs - previousMs) / 1000.0 * MAX_SPEED + offLine)
            val inWindow = geometry.closest(position, previousS, window, forward)
            val anywhere = geometry.closest(position)
            jumped = anywhere.distance < inWindow.distance - settings.jumpMarginM
            point = if (jumped) anywhere else inWindow
        }
        s = point.s
        offLine = point.distance
        if (!jumped && !gap && previousS != null && previousMs != null) {
            evidence(point.s - previousS, previousMs, timeMs)?.let { cues += it }
        }

        val here = point.s
        val left = if (forward) geometry.length - here else here
        val targetS = (if (forward) here + settings.pushM else here - settings.pushM).coerceIn(0.0, geometry.length)
        if (!endAnnounced && (if (forward) targetS >= geometry.length else targetS <= 0.0)) {
            endAnnounced = true
            cues += if (forward) VectorCue.RouteComplete else VectorCue.RouteStart
        }
        val bearing = geometry.bearingTo(position, targetS)
            ?: (geometry.lineBearingAt(targetS) + if (forward) 0.0 else 180.0)
        val headingDeg = roundHeading(bearing)
        guidance = Guidance(forward, here, point.distance, left, headingDeg, geometry.pointAt(targetS))

        val offTarget = heading != null && angle(heading.toDouble(), bearing) >= OFF_TARGET_DEG
        offTargetFixes = if (offTarget) offTargetFixes + 1 else 0
        val spoken = lastSpokenHeading
        val changed = spoken == null || angle(headingDeg.toDouble(), spoken.toDouble()) >= CHANGE_DEG
        val repeat = offTargetFixes >= OFF_TARGET_FIXES
        val lastHeadingCue = lastHeadingCueMs
        if ((changed || repeat) && (lastHeadingCue == null || nowMs - lastHeadingCue >= MIN_HEADING_INTERVAL_MS)) {
            cues += VectorCue.Heading(headingDeg, farFromLine(point.distance))
            lastSpokenHeading = headingDeg
            lastHeadingCueMs = nowMs
            offTargetFixes = 0
        }
        if (cues.isNotEmpty()) lastCueMs = max(lastCueMs, nowMs)
        return cues
    }

    /** The movement along the line since the previous fix, [ds]; returns the change of direction, if it comes. */
    private fun evidence(ds: Double, previousMs: Long, timeMs: Long): VectorCue? {
        val along = if (forward) ds >= EVIDENCE_M else ds <= -EVIDENCE_M
        val against = if (forward) ds <= -EVIDENCE_M else ds >= EVIDENCE_M
        if (along) {
            againstSinceMs = null
            againstM = 0.0
            return null
        }
        if (!against) return null
        val since = againstSinceMs ?: previousMs.also { againstSinceMs = it; againstM = 0.0 }
        againstM += abs(ds)
        if (timeMs - since < settings.reversalMs || againstM < settings.reversalM) return null
        forward = !forward
        againstSinceMs = null
        againstM = 0.0
        endAnnounced = false
        val here = s ?: return null
        return if (forward) VectorCue.Resuming((geometry.length - here).roundToInt())
        else VectorCue.Returning(here.roundToInt())
    }

    /** Longer than 1.5 times the usual interval: fixes were lost. */
    private fun isGap(interval: Long): Boolean {
        if (intervals.isEmpty()) return false
        val sorted = intervals.sorted()
        return interval > GAP_FACTOR * sorted[sorted.size / 2]
    }

    private fun farFromLine(offLineM: Double): Int? = if (offLineM > FAR_FROM_LINE_M) offLineM.roundToInt() else null

    companion object {
        /** The least movement along the line that tells a direction, m. */
        const val EVIDENCE_M = 20.0
        /** Faster than any of these aircraft, m/s: the window grows by this much a second without a fix. */
        const val MAX_SPEED = 50.0
        const val GAP_FACTOR = 1.5
        const val INTERVALS_KEPT = 9
        const val BURST_MS = 250L
        /** A new heading is told when the target moved this much since the last one told. */
        const val CHANGE_DEG = 10.0
        /** The heading is told again when the aircraft's is this far off it ... */
        const val OFF_TARGET_DEG = 20.0
        /** ... at this many fixes in a row. */
        const val OFF_TARGET_FIXES = 2
        const val MIN_HEADING_INTERVAL_MS = 4_000L
        /** Farther from the line, the cues tell the distance to it. */
        const val FAR_FROM_LINE_M = 300.0

        /** 5 to 360, by 5: north is 360. */
        fun roundHeading(bearing: Double): Int {
            val r = (((bearing / 5.0).roundToInt() * 5) % 360 + 360) % 360
            return if (r == 0) 360 else r
        }

        /** The angle between two bearings, 0 to 180. */
        fun angle(a: Double, b: Double): Double = abs(((a - b) % 360.0 + 540.0) % 360.0 - 180.0)
    }
}
