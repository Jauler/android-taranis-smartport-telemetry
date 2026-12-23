package crazydude.com.telemetry.operation.processors

import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TrafficMerger
import crazydude.com.telemetry.operation.TrafficSource

/**
 * Finds the traffic feeds which went stale, nothing for [staleAfterMs], and makes the one list
 * of aircraft from the others. The list stays the same object while nothing changes.
 */
class TrafficProcessor(private val staleAfterMs: () -> Long) : FlightOperation.Processor {

    override fun process(pass: FlightOperation.Pass) {
        val sample = pass.sample
        if (sample !is Sample.Traffic && sample !is Sample.TrafficFeed && sample !is Sample.Heartbeat) return
        val feeds = pass.environment.trafficFeeds
        var changed = sample !is Sample.Heartbeat
        if (feeds.isNotEmpty()) {
            val limit = staleAfterMs()
            for (feed in feeds.values) {
                val stale = pass.nowMs - (feed.updatedAtMs ?: feed.startedAtMs) >= limit
                if (stale != feed.stale) {
                    feed.stale = stale
                    if (stale) feed.aircraft = emptyList()
                    changed = true
                }
            }
        }
        if (!changed) return
        pass.environment.traffic = TrafficMerger.merge(
            feeds[TrafficSource.FR24]?.aircraft.orEmpty(),
            feeds[TrafficSource.HTTPS]?.aircraft.orEmpty()
        )
    }

    companion object {
        /** A minute, or three polls when polling is that slow. */
        fun staleAfterMs(pollIntervalSec: Int): Long = maxOf(60_000L, 3 * pollIntervalSec * 1000L)
    }
}
