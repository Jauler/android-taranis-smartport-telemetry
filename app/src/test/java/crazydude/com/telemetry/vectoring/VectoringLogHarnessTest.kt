package crazydude.com.telemetry.vectoring

import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.protocol.CrsfProtocol
import crazydude.com.telemetry.protocol.decoder.DataDecoder
import crazydude.com.telemetry.protocol.decoder.DataDecoder.Companion.FlyMode
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Vectoring over real flights, run by hand: it is skipped unless the folder of the logs is given,
 * `-Dvectoring.logs=<folder>` (searched for *.tlm, subfolders too). The report goes to
 * build/vectoring-harness.txt.
 *
 * - Each log is decoded with the app's CRSF parser (other protocols give no fixes, and are left out).
 * - The logs have no clock: the link statistics frames, which come at a steady rate, are the
 *   clock, their rate found for each log from the distance between fixes over the ground speed.
 * - Each flight (from an armed report to a disarmed one) is guided along its own outbound track,
 *   simplified: up to the fix farthest from where it was armed.
 * - For a range of settings it reports how long after the turn back the change of direction
 *   was confirmed, the changes of direction that were not that one, how often headings were
 *   told, and how far the told headings were from the way the aircraft went.
 */
class VectoringLogHarnessTest {

    private sealed class Item(val link: Int) {
        class Fix(link: Int, val position: Position, val speedMs: Double, val gpsFix: Boolean, val heading: Float?) : Item(link)
        class Arm(link: Int, val armed: Boolean, val mode: FlyMode?) : Item(link)
    }

    private class Log(val name: String, val items: List<Item>, val msPerLink: Double)

    /** [items]: from the end of the flight before (or the log's start), so the fixes before arming are known too. */
    private class Flight(val log: Log, val name: String, val items: List<Item>, val armMs: Long, val plan: List<Position>, val turnMs: Long, val outboundM: Double)

    private class Outcome(
        /** From the fix farthest out to the turn back confirmed; null: never confirmed. */
        val delayMs: Long?,
        /** Changes of direction the aircraft then kept to, besides the turn back. */
        val kept: Int,
        /** Changes of direction the aircraft did not keep to: it did not go on 300 m (or to the end) before the next. */
        val flaps: List<String>,
        val headingCues: Int,
        val minutes: Double,
        val errorsOut: List<Double>,
        val errorsBack: List<Double>,
        val offLineBack: List<Double>,
        val cues: List<Pair<Long, VectorCue>>
    )

    @Test
    fun overRealLogs() {
        val folder = System.getProperty("vectoring.logs")
        assumeTrue("no -Dvectoring.logs given", folder != null)
        val files = File(folder!!).walkTopDown().filter { it.isFile && it.name.endsWith(".tlm") }.sortedBy { it.path }.toList()
        val report = StringBuilder()
        val logs = files.mapNotNull { decode(it, report) }
        val flights = logs.flatMap { flights(it, report) }
        report.append("\n${flights.size} flights out and back, from ${logs.size} logs\n")

        val defaults = VectoringSettings()
        val sweeps = ArrayList<VectoringSettings>()
        for (push in listOf(200.0, 300.0, 500.0, 600.0)) for (reversal in listOf(100.0, 150.0, 250.0)) for (time in listOf(5_000L, 10_000L, 20_000L)) {
            sweeps += defaults.copy(pushM = push, reversalM = reversal, reversalMs = time)
        }
        report.append("\n%-26s %5s %5s %5s %5s %5s %7s %7s %7s %7s\n".format("settings", "delay", "p90", "max", "flaps", "kept", "hdg/min", "out", "err out", "err bk"))
        for (s in sweeps) {
            val outcomes = flights.map { run(it, s) }
            val delays = outcomes.mapNotNull { it.delayMs }.sorted()
            val missed = outcomes.count { it.delayMs == null }
            val rate = outcomes.sumBy { it.headingCues } / outcomes.sumByDouble { it.minutes }
            val outMinutes = flights.sumByDouble { (it.turnMs - it.armMs) / 60000.0 }
            val outCues = outcomes.zip(flights).sumBy { (o, f) -> o.cues.count { it.second is VectorCue.Heading && it.first < f.turnMs } }
            report.append("%-26s %5s %5s %5s %5d %5d %7.1f %7.1f %7.1f %7.1f%s\n".format(
                "push %.0f rev %.0f m %d s".format(s.pushM, s.reversalM, s.reversalMs / 1000),
                seconds(median(delays)), seconds(delays.getOrNull(delays.size * 9 / 10)), seconds(delays.lastOrNull()),
                outcomes.sumBy { it.flaps.size }, outcomes.sumBy { it.kept }, rate, outCues / outMinutes, median(outcomes.flatMap { it.errorsOut }), median(outcomes.flatMap { it.errorsBack }),
                if (missed > 0) "  ($missed turns back not confirmed)" else ""))
        }

        report.append("\nWith the defaults, flight by flight:\n")
        for (f in flights) {
            val o = run(f, defaults)
            val counts = o.cues.groupingBy { it.second.javaClass.simpleName }.eachCount().toSortedMap()
            report.append("%-30s out %4.1f km, %4.1f min: turn back confirmed %s, err out %4.1f back %4.1f, off line back %4.0f m, %d kept; %s%s\n".format(
                f.name, f.outboundM / 1000, o.minutes, o.delayMs?.let { seconds(it) + " s after" } ?: "never",
                median(o.errorsOut), median(o.errorsBack), median(o.offLineBack), o.kept, counts,
                if (o.flaps.isEmpty()) "" else "\n    flaps: " + o.flaps.joinToString()))
        }
        File("build").mkdirs()
        File("build/vectoring-harness.txt").writeText(report.toString())
        println(report)
    }

    /** What the decoder tells, in the order it tells it. */
    private class Collector : DataDecoder.Companion.DefaultDecodeListener() {
        val items = ArrayList<Item>()
        /** Link statistics frames so far: the clock. */
        var link = 0
        private var heading: Float? = null
        private var satellites = 0
        private var pending: Position? = null

        override fun onUpLqData(lq: Int) { link++ }
        override fun onHeadingData(heading: Float) { this.heading = (heading + 360f) % 360f }
        override fun onGPSState(satellites: Int, gpsFix: Boolean) { this.satellites = satellites }
        override fun onGPSData(latitude: Double, longitude: Double) { pending = Position(latitude, longitude) }
        override fun onGSpeedData(speed: Float) {
            // the last of a GPS frame
            val p = pending ?: return
            pending = null
            items += Item.Fix(link, p, speed / 3.6, satellites > 6, heading)
        }
        override fun onFlyModeData(armed: Boolean, heading: Boolean, firstFlightMode: FlyMode?, secondFlightMode: FlyMode?) {
            items += Item.Arm(link, armed, firstFlightMode)
        }
    }

    private fun decode(file: File, report: StringBuilder): Log? {
        val collector = Collector()
        val protocol = CrsfProtocol(collector)
        for (b in file.readBytes()) protocol.process(b.toInt() and 0xFF)
        val items = collector.items
        val link = collector.link
        val name = file.name
        val fixes = items.filterIsInstance<Item.Fix>()
        // the clock: link statistics frames between fixes, over the time the ground speed says it took
        val samples = ArrayList<Double>()
        for (i in 1 until fixes.size) {
            val a = fixes[i - 1]
            val b = fixes[i]
            val links = b.link - a.link
            val v = (a.speedMs + b.speedMs) / 2
            val d = distance(a.position, b.position)
            if (links > 0 && a.speedMs > 15 / 3.6 && b.speedMs > 15 / 3.6 && abs(a.speedMs - b.speedMs) < 0.25 * v && d > 2) {
                samples += d / v * 1000 / links
            }
        }
        if (samples.size < 10) { report.append("$name: too little flight to tell the clock (${fixes.size} fixes, $link link frames)\n"); return null }
        val msPerLink = median(samples)
        val arms = items.filterIsInstance<Item.Arm>()
        report.append("%s: %d fixes, %.1f link frames/s, %.1f min, %d flight mode reports (%d armed)\n".format(
            name, fixes.size, 1000 / msPerLink, link * msPerLink / 60000, arms.size, arms.count { it.armed }))
        return Log(name, items, msPerLink)
    }

    /** The flights of a log, from an armed report to a disarmed one, that went out at least a kilometre. */
    private fun flights(log: Log, report: StringBuilder): List<Flight> {
        val result = ArrayList<Flight>()
        var start: Int? = null
        var previousEnd = 0
        fun close(end: Int) {
            val from = start ?: return
            start = null
            val fed = log.items.subList(previousEnd, end)
            previousEnd = end
            val items = log.items.subList(from, end)
            val fixes = items.filterIsInstance<Item.Fix>().filter { it.gpsFix }
            if (fixes.size < 20) return
            val home = fixes.first().position
            val far = fixes.maxBy { distance(home, it.position) }!!
            val farIndex = fixes.indexOf(far)
            val outbound = fixes.subList(0, farIndex + 1).map { it.position }
            val outboundM = distance(home, far.position)
            if (outboundM < 1000) return
            val plan = simplify(outbound, 25.0)
            val name = "${log.name} #${result.size + 1}"
            result += Flight(log, name, fed, (items.first().link * log.msPerLink).toLong(), plan, (far.link * log.msPerLink).toLong(), outboundM)
        }
        for ((i, item) in log.items.withIndex()) {
            if (item !is Item.Arm) continue
            if (item.armed && start == null) start = i
            if (!item.armed && start != null) close(i + 1)
        }
        close(log.items.size)
        if (log.items.none { it is Item.Arm }) report.append("${log.name}: no flight mode reports, no flights\n")
        return result
    }

    /** Guides the flight with the settings, as the monitor will: every fix, every armed report, a pass every second. */
    private fun run(flight: Flight, settings: VectoringSettings): Outcome {
        val geometry = RouteGeometry.of(flight.plan)!!
        val tracker = RouteTracker("plan", "plan", geometry, settings)
        val cues = ArrayList<Pair<Long, VectorCue>>()
        var tick = (flight.items.first().link * flight.log.msPerLink).toLong()
        var previous: Position? = null
        var lastMs = flight.armMs
        /** After every fix: when, and where along the line. */
        val along = ArrayList<Pair<Long, Double>>()
        val offLineBack = ArrayList<Double>()
        val errorsOut = ArrayList<Double>()
        val errorsBack = ArrayList<Double>()
        var courseFrom: Item.Fix? = null
        var guidedHeading: Int? = null
        items@ for (item in flight.items) {
            val t = (item.link * flight.log.msPerLink).toLong()
            while (tick + 1000 <= t) {
                tick += 1000
                tracker.tick(tick).forEach { cues += tick to it }
            }
            lastMs = t
            when (item) {
                is Item.Arm -> if (item.mode != FlyMode.FAILSAFE || !item.armed) tracker.armed(item.armed, t).forEach { cues += t to it }
                is Item.Fix -> {
                    if (!item.gpsFix) continue@items
                    if (item.position == previous) {
                        tracker.positionReport(t).forEach { cues += t to it }
                        continue@items
                    }
                    previous = item.position
                    // how far the heading told was from the way the aircraft then went
                    val from = courseFrom
                    if (from == null) courseFrom = item
                    else if (distance(from.position, item.position) >= 30) {
                        val course = bearing(from.position, item.position)
                        guidedHeading?.let { (if (from.link * flight.log.msPerLink < flight.turnMs) errorsOut else errorsBack) += RouteTracker.angle(it.toDouble(), course) }
                        courseFrom = item
                        guidedHeading = tracker.guidance?.headingDeg
                    }
                    tracker.fix(item.position, t, item.heading).forEach { cues += t to it }
                    if (guidedHeading == null) guidedHeading = tracker.guidance?.headingDeg
                    tracker.guidance?.let {
                        along += t to it.s
                        if (t >= flight.turnMs) offLineBack += it.offLineM
                    }
                }
            }
        }
        val changes = cues.filter { it.second is VectorCue.Returning || it.second is VectorCue.Resuming }
        val expected = changes.firstOrNull { it.first >= flight.turnMs && it.second is VectorCue.Returning }
        // in hindsight: did the aircraft keep to the new direction, 300 m (or to the end) before the next change?
        var kept = 0
        val flaps = ArrayList<String>()
        for ((i, change) in changes.withIndex()) {
            val forward = change.second is VectorCue.Resuming
            val until = changes.getOrNull(i + 1)?.first ?: Long.MAX_VALUE
            val s0 = along.lastOrNull { it.first <= change.first }?.second ?: continue
            val progress = along.filter { it.first > change.first && it.first < until }.map { (it.second - s0) * if (forward) 1 else -1 }.max() ?: 0.0
            val toEnd = if (forward) geometry.length - s0 else s0
            if (progress >= minOf(300.0, toEnd - 50)) {
                if (change !== expected) kept++
            } else {
                flaps += "${change.second.javaClass.simpleName} at ${seconds(change.first - flight.armMs)} s"
            }
        }
        return Outcome(expected?.let { it.first - flight.turnMs }, kept, flaps, cues.count { it.first >= flight.armMs && it.second is VectorCue.Heading },
            (lastMs - flight.armMs) / 60000.0, errorsOut, errorsBack, offLineBack, cues.filter { it.first >= flight.armMs })
    }

    companion object {
        private const val METERS_PER_DEG = 6371009.0 * Math.PI / 180.0

        fun distance(a: Position, b: Position): Double {
            val x = (b.lon - a.lon) * METERS_PER_DEG * cos(Math.toRadians((a.lat + b.lat) / 2))
            val y = (b.lat - a.lat) * METERS_PER_DEG
            return hypot(x, y)
        }

        fun bearing(a: Position, b: Position): Double {
            val x = (b.lon - a.lon) * cos(Math.toRadians((a.lat + b.lat) / 2))
            val y = b.lat - a.lat
            return (Math.toDegrees(atan2(x, y)) + 360) % 360
        }

        /** Douglas-Peucker: the fewest points that keep the line within [tolerance] metres. */
        fun simplify(points: List<Position>, tolerance: Double): List<Position> {
            if (points.size < 3) return points
            val keep = BooleanArray(points.size)
            keep[0] = true
            keep[points.size - 1] = true
            val stack = ArrayList<Pair<Int, Int>>()
            stack += 0 to points.size - 1
            while (stack.isNotEmpty()) {
                val (a, b) = stack.removeAt(stack.size - 1)
                var worst = -1
                var worstD = tolerance
                for (i in a + 1 until b) {
                    val d = offLine(points[i], points[a], points[b])
                    if (d > worstD) { worst = i; worstD = d }
                }
                if (worst >= 0) {
                    keep[worst] = true
                    stack += a to worst
                    stack += worst to b
                }
            }
            return points.filterIndexed { i, _ -> keep[i] }
        }

        private fun offLine(p: Position, a: Position, b: Position): Double {
            val k = METERS_PER_DEG * cos(Math.toRadians(a.lat))
            val bx = (b.lon - a.lon) * k; val by = (b.lat - a.lat) * METERS_PER_DEG
            val px = (p.lon - a.lon) * k; val py = (p.lat - a.lat) * METERS_PER_DEG
            val len2 = bx * bx + by * by
            val t = if (len2 == 0.0) 0.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
            return hypot(px - t * bx, py - t * by)
        }

        fun median(values: List<Double>): Double = if (values.isEmpty()) Double.NaN else values.sorted()[values.size / 2]
        fun median(values: List<Long>): Long? = values.sorted().getOrNull(values.size / 2)
        fun seconds(ms: Long?): String = ms?.let { (it / 1000.0).roundToInt().toString() } ?: "-"
    }
}
