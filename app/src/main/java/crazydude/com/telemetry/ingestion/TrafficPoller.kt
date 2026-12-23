package crazydude.com.telemetry.ingestion

import crazydude.com.telemetry.api.HttpStatusException
import crazydude.com.telemetry.api.LoginRejectedException
import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Aircraft
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TrafficSource

/**
 * Asks a traffic source for the aircraft around the pilot, every poll interval, and hands them
 * over as [Sample.Traffic]. A fetch that fails hands over nothing: the flight operation keeps the
 * last aircraft until they are stale. Runs from app start, with or without a link or a screen.
 *
 * After an error of the server the wait doubles with each failure in a row, up to a minute;
 * without a network it does not, so that the aircraft are back soon after it is. A refused login
 * ends the polling, until the source is started again.
 */
class TrafficPoller(
    private val source: TrafficSource,
    private val intervalMs: () -> Long,
    private val pilotPosition: () -> Position?,
    private val sink: (Sample) -> Unit,
    private val log: (String) -> Unit,
    private val scheduler: ZoneSource.Scheduler = ZoneSource.ExecutorScheduler()
) {

    private val lock = Any()
    /** What fetches while the source is on; a new object for each start, so that the end of an
     * old fetch is not taken for one of the new. */
    private var run: Run? = null

    private inner class Run(val fetch: (Position) -> List<Aircraft>) {
        var pending: ZoneSource.Cancellable? = null
        var failures = 0
    }

    val running: Boolean
        get() = synchronized(lock) { run != null }

    /** Why nothing comes, in words; null: all is well, or it is off. */
    @Volatile
    var error: String? = null
        private set

    /** The login was refused: polling has ended. */
    @Volatile
    var rejected = false
        private set

    /** Starts over if running. */
    fun start(fetch: (Position) -> List<Aircraft>) {
        val started = Run(fetch)
        synchronized(lock) {
            run?.pending?.cancel()
            run = started
            error = null
            rejected = false
            sink(Sample.TrafficFeed(source, true))
            schedule(started, intervalMs())
        }
    }

    /** Its aircraft are not shown any more. */
    fun stop() {
        synchronized(lock) {
            val stopped = run ?: return
            stopped.pending?.cancel()
            run = null
            error = null
            rejected = false
            sink(Sample.TrafficFeed(source, false))
        }
    }

    fun release() {
        stop()
        scheduler.shutdown()
    }

    private fun schedule(run: Run, delayMs: Long) {
        run.pending = scheduler.schedule(delayMs) { poll(run) }
    }

    private fun poll(polled: Run) {
        if (synchronized(lock) { run !== polled }) return
        var aircraft: List<Aircraft>? = null
        var failure: Exception? = null
        val pilot = pilotPosition()
        if (pilot != null) {
            try {
                aircraft = polled.fetch(pilot)
            } catch (e: Exception) {
                failure = e
            }
        }
        synchronized(lock) {
            if (run !== polled) return
            if (aircraft != null) {
                polled.failures = 0
                error = null
                log("Fetched ${aircraft.size} aircraft")
                sink(Sample.Traffic(source, aircraft))
            } else {
                error = if (failure == null) "phone location not available" else failure.message ?: failure.toString()
                log("No aircraft: $error")
            }
            if (failure is LoginRejectedException) {
                rejected = true
                return
            }
            if (failure is HttpStatusException) polled.failures++ else polled.failures = 0
            schedule(polled, delayMs(intervalMs(), polled.failures))
        }
    }

    companion object {
        private const val MAX_BACKOFF_MS = 60_000L

        /** The wait after [failures] errors of the server in a row. */
        fun delayMs(intervalMs: Long, failures: Int): Long {
            var delay = intervalMs
            repeat((failures - 1).coerceIn(0, 10)) { delay *= 2 }
            return minOf(delay, maxOf(intervalMs, MAX_BACKOFF_MS))
        }
    }
}
