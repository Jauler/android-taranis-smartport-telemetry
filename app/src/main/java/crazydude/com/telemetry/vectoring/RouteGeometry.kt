package crazydude.com.telemetry.vectoring

import crazydude.com.telemetry.maps.Position
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A flight plan as a line to measure along. Its waypoints are put on a flat local grid (metres
 * east and north of the plan's centre), and every point on the line has its distance along the
 * line from the start, `s`: 0 at the start, [length] at the end. Over the few tens of kilometres
 * of a plan the grid is accurate to well under a percent.
 *
 * Waypoints repeated one after the other are dropped: a segment of no length has no direction.
 * Make one with [of].
 */
class RouteGeometry private constructor(private val lat0: Double, private val lon0: Double, private val xs: DoubleArray, private val ys: DoubleArray) {

    /** A point on the line: [s] along it, [distance] from the position asked about, and the line's [bearingDeg] there. */
    class Point(val s: Double, val distance: Double, val bearingDeg: Double)

    private val metersPerDegLon = METERS_PER_DEG * cos(Math.toRadians(lat0))
    /** `s` at every waypoint. */
    private val cumulative = DoubleArray(xs.size).also {
        for (i in 1 until xs.size) it[i] = it[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
    }

    val length: Double get() = cumulative.last()

    /**
     * The point of the line closest to [position].
     *
     * @param sHint with [window]: only the part of the line within [window] of [sHint] (along
     * the line) is searched. Without: the whole line.
     * @param forward with [sHint]: among the points nearly as close as the closest one (within
     * [NEAR_EQUAL_M]), the nearest to [sHint] ahead of it in this direction, if there is one.
     * Where the plan turns back on itself (the far end of an out-and-back on one path), the
     * part the aircraft is going on to.
     * @param preferStart whole line only: among the points nearly as close as the closest one,
     * the one nearest the start. Where the plan comes back on itself, its outbound part.
     */
    fun closest(
        position: Position,
        sHint: Double? = null,
        window: Double = Double.POSITIVE_INFINITY,
        forward: Boolean = true,
        preferStart: Boolean = false
    ): Point {
        val px = x(position)
        val py = y(position)
        val hint = sHint?.coerceIn(0.0, length)
        val candidates = ArrayList<Point>(xs.size)
        for (i in 0 until xs.size - 1) {
            val segmentStart = cumulative[i]
            val segmentLength = cumulative[i + 1] - segmentStart
            var from = 0.0
            var to = 1.0
            if (hint != null) {
                val lo = max(segmentStart, hint - window)
                val hi = min(cumulative[i + 1], hint + window)
                if (lo > hi) continue
                from = (lo - segmentStart) / segmentLength
                to = (hi - segmentStart) / segmentLength
            }
            val dx = xs[i + 1] - xs[i]
            val dy = ys[i + 1] - ys[i]
            val t = (((px - xs[i]) * dx + (py - ys[i]) * dy) / (segmentLength * segmentLength)).coerceIn(from, to)
            val distance = hypot(xs[i] + t * dx - px, ys[i] + t * dy - py)
            candidates.add(Point(segmentStart + t * segmentLength, distance, bearing(dx, dy)))
        }
        val nearest = candidates.minBy { it.distance }!!
        val near = candidates.filter { it.distance <= nearest.distance + NEAR_EQUAL_M }
        return when {
            hint != null -> {
                val ahead = near.filter { if (forward) it.s >= hint else it.s <= hint }
                (if (ahead.isNotEmpty()) ahead else near).minBy { abs(it.s - hint) }!!
            }
            preferStart -> near.minBy { it.s }!!
            else -> nearest
        }
    }

    /** The point of the line at [s], which is kept within the line's ends. */
    fun pointAt(s: Double): Position {
        val (x, y) = localAt(s)
        return Position(lat0 + y / METERS_PER_DEG, lon0 + x / metersPerDegLon)
    }

    /** The bearing from [position] to the point of the line at [s], degrees from north; null when the position is on that point. */
    fun bearingTo(position: Position, s: Double): Double? {
        val (x, y) = localAt(s)
        val dx = x - x(position)
        val dy = y - y(position)
        return if (hypot(dx, dy) < 1.0) null else bearing(dx, dy)
    }

    /** The line's own direction at [s], from the start toward the end, degrees from north. */
    fun lineBearingAt(s: Double): Double {
        val i = segmentAt(s)
        return bearing(xs[i + 1] - xs[i], ys[i + 1] - ys[i])
    }

    private fun localAt(s: Double): Pair<Double, Double> {
        val clamped = s.coerceIn(0.0, length)
        val i = segmentAt(clamped)
        val t = (clamped - cumulative[i]) / (cumulative[i + 1] - cumulative[i])
        return Pair(xs[i] + t * (xs[i + 1] - xs[i]), ys[i] + t * (ys[i + 1] - ys[i]))
    }

    /** The index of the segment [s] is on: the last one whose start is at or before it. */
    private fun segmentAt(s: Double): Int {
        var lo = 0
        var hi = xs.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (cumulative[mid] <= s) lo = mid else hi = mid - 1
        }
        return lo
    }

    private fun x(p: Position) = (p.lon - lon0) * metersPerDegLon
    private fun y(p: Position) = (p.lat - lat0) * METERS_PER_DEG

    companion object {
        private const val METERS_PER_DEG = 6371009.0 * Math.PI / 180.0
        /** How much farther than the closest point another point may be and still count as about as close. */
        const val NEAR_EQUAL_M = 25.0

        /** The plan's line; null when it has fewer than two distinct waypoints. */
        fun of(waypoints: List<Position>): RouteGeometry? {
            if (waypoints.size < 2) return null
            val lat0 = (waypoints.minBy { it.lat }!!.lat + waypoints.maxBy { it.lat }!!.lat) / 2
            val lon0 = (waypoints.minBy { it.lon }!!.lon + waypoints.maxBy { it.lon }!!.lon) / 2
            val perLon = METERS_PER_DEG * cos(Math.toRadians(lat0))
            val xs = ArrayList<Double>()
            val ys = ArrayList<Double>()
            for (p in waypoints) {
                val x = (p.lon - lon0) * perLon
                val y = (p.lat - lat0) * METERS_PER_DEG
                if (xs.isNotEmpty() && hypot(x - xs.last(), y - ys.last()) < 0.01) continue
                xs.add(x)
                ys.add(y)
            }
            if (xs.size < 2) return null
            return RouteGeometry(lat0, lon0, xs.toDoubleArray(), ys.toDoubleArray())
        }

        private fun bearing(dx: Double, dy: Double): Double = (Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0
    }
}
