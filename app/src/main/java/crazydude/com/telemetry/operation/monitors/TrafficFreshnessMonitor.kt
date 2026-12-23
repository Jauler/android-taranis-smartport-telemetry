package crazydude.com.telemetry.operation.monitors

import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.Flight
import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TrafficSource

/**
 * Tells when the aircraft data of a source stops coming (whatever the cause: no network, a
 * server error, a rejected login, no phone position), and when it comes again: silence must not
 * be taken for an empty sky. Once without a flight; during a live flight again every [repeatMs],
 * and at once when the flight begins without data. A source which is off, or not set up, is not lost.
 */
class TrafficFreshnessMonitor(private val repeatMs: Long = REPEAT_MS) : FlightOperation.Monitor {

    /** The sources told lost. */
    private var told: Set<TrafficSource> = emptySet()
    /** When it was last told during this flight. */
    private var toldInFlightAtMs: Long? = null

    override fun check(pass: FlightOperation.Pass) {
        when (pass.sample) {
            is Sample.Traffic, is Sample.TrafficFeed, is Sample.Heartbeat -> {}
            else -> return
        }
        val feeds = pass.environment.trafficFeeds
        val lost = feeds.filterValues { it.stale }.keys.toSet()
        if (lost.isEmpty() && told.isEmpty()) return
        val inFlight = pass.flight?.kind == Flight.Kind.LIVE

        // a source started anew has brought nothing yet: not lost, but not restored either
        val restored = (told - lost).filterTo(LinkedHashSet()) { feeds[it]?.updatedAtMs != null }
        if (restored.isNotEmpty()) {
            pass.emit(Event.TrafficRestored(restored, lost.isEmpty(), inFlight))
        }
        val last = toldInFlightAtMs
        val due = inFlight && (last == null || pass.nowMs - last >= repeatMs)
        if (lost.isNotEmpty() && ((lost - told).isNotEmpty() || due)) {
            pass.emit(Event.TrafficLost(lost, lost.size == feeds.size, inFlight))
            if (inFlight) toldInFlightAtMs = pass.nowMs
        }
        told = lost
        if (lost.isEmpty()) toldInFlightAtMs = null
    }

    override fun onFlightChanged() {
        toldInFlightAtMs = null
    }

    companion object {
        const val REPEAT_MS = 120_000L
    }
}
