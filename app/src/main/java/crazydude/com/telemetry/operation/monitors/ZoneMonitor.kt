package crazydude.com.telemetry.operation.monitors

import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.Flight
import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.Sensor
import crazydude.com.telemetry.operation.Zone

/**
 * Warns while the drone is in a zone where flying is prohibited or needs an authorisation: at
 * once on entering one, then again every [repeatMs] as long as it stays in one, naming the strictest zone it is in at the time. Moving on into a stricter zone is
 * warned of at once; into another zone of the same kind is not: the control zones around the
 * airports are cut into many sectors side by side. The drone's height is not compared with the
 * zone's limits: the warning gives them instead.
 *
 * Quiet without a fresh GPS position (link lost, drone off), and for a replay: a replayed
 * flight and today's zones have nothing to do with each other.
 */
class ZoneMonitor(private val repeatMs: Long = REPEAT_MS) : FlightOperation.Monitor {

    /** The zone warned of last and when; kept after leaving it, so a border crossed back and
     * forth (GPS jitter, or sectors side by side) does not repeat the warning faster than [repeatMs]. */
    private var warnedZone: Zone? = null
    private var warnedAtMs = Long.MIN_VALUE

    private var checkedPosition: Position? = null
    private var checkedZones: List<Zone>? = null
    private var checkedAtMs = Long.MIN_VALUE
    private var inside: Zone? = null

    override fun check(pass: FlightOperation.Pass) {
        when (pass.sample) {
            is Sample.Telemetry, is Sample.Heartbeat, is Sample.Zones -> {}
            else -> return
        }
        val flight = pass.flight ?: return
        if (flight.kind != Flight.Kind.LIVE) return
        val position = flight.values.position ?: return
        if (!flight.values.gpsFix || Sensor.GPS in flight.stale) return
        val zones = pass.environment.zones
        val zone = strictestAt(position, zones, pass.nowMs) ?: return
        val now = pass.nowMs
        val stricter = zone.restriction.severity > (warnedZone?.restriction?.severity ?: 0)
        if (stricter || warnedAtMs == Long.MIN_VALUE || now - warnedAtMs >= repeatMs) {
            warnedZone = zone
            warnedAtMs = now
            pass.emit(Event.ZoneWarning(zone))
        }
    }

    /** The zone found for the same position and zones is reused, re-checked at least once a minute
     * (a temporary zone starts or ends). */
    private fun strictestAt(position: Position, zones: List<Zone>, nowMs: Long): Zone? {
        if (position == checkedPosition && zones === checkedZones && nowMs - checkedAtMs < 60_000) return inside
        checkedPosition = position.copy()
        checkedZones = zones
        checkedAtMs = nowMs
        inside = strictest(zones, position, nowMs)
        return inside
    }

    override fun onFlightChanged() {
        warnedZone = null
        warnedAtMs = Long.MIN_VALUE
        checkedPosition = null
        checkedZones = null
        inside = null
    }

    companion object {
        /** Half as often as the traffic warnings (every 10 s by default): a zone is there for good. */
        const val REPEAT_MS = 20_000L

        /** The active warning zone at the position, the strictest first, then the lowest. */
        fun strictest(zones: List<Zone>, position: Position, nowMs: Long): Zone? =
            zones.asSequence()
                .filter { it.restriction.warns && it.activeAt(nowMs) && it.contains(position.lat, position.lon) }
                .sortedWith(compareByDescending<Zone> { it.restriction.severity }.thenBy { it.lowerMeters ?: 0 }.thenBy { it.name })
                .firstOrNull()
    }
}
