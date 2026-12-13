package crazydude.com.telemetry.ingestion

import android.util.Log
import crazydude.com.telemetry.api.UtmClient
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.Zone
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * The drone zones, as [Sample.Zones]. On [start] hands over the stored copy at once (so that the
 * zones are there without a network), then downloads them once; a failed download is tried again
 * after 30 s, 1, 2, 4... minutes, at most every 30 minutes, until one succeeds. A good download is
 * stored before it is handed over, so a bad one never replaces what was there.
 */
class ZoneSource(
    private val store: ZoneStore,
    private val sink: (Sample) -> Unit,
    private val client: UtmClient = UtmClient(),
    private val scheduler: Scheduler = ExecutorScheduler(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = { Log.i(TAG, it) }
) {

    /** Runs tasks one at a time, in order, on its own thread. */
    interface Scheduler {
        fun schedule(delayMs: Long, task: () -> Unit): Cancellable
        fun shutdown()
    }

    interface Cancellable {
        fun cancel()
    }

    private val lock = Any()
    private var running = false
    private var done = false
    private var failures = 0
    private var pending: Cancellable? = null
    private var etag: String? = null
    /** The zones handed over last (the stored or downloaded copy). */
    private var zones: List<Zone>? = null

    val isRunning: Boolean
        get() = synchronized(lock) { running }

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            done = false
            failures = 0
            pending = scheduler.schedule(0) {
                loadStored()
                fetch()
            }
        }
    }

    /** Hands over no zones: they are neither shown nor warned about. */
    fun stop() {
        synchronized(lock) {
            if (!running) return
            running = false
            pending?.cancel()
            pending = null
        }
        sink(Sample.Zones(emptyList(), null))
    }

    /** The network came back: a download waiting for its retry is tried now. */
    fun onNetworkAvailable() {
        synchronized(lock) {
            if (!running || done || failures == 0) return
            pending?.cancel()
            pending = scheduler.schedule(0) { fetch() }
        }
    }

    fun release() {
        stop()
        scheduler.shutdown()
    }

    private fun loadStored() {
        val stored = store.load() ?: return
        try {
            val parsed = ZoneParser.parse(stored.json)
            etag = stored.etag
            zones = parsed
            hand(Sample.Zones(parsed, stored.fetchedAtMs))
            log("Loaded ${parsed.size} stored zones")
        } catch (e: Exception) {
            // a copy that does not parse is no copy: download it whole
            etag = null
            log("Stored zones unreadable: $e")
        }
    }

    private fun fetch() {
        if (!isRunning) return
        try {
            val now = clock()
            when (val result = client.fetch(etag)) {
                is UtmClient.Result.Data -> {
                    val parsed = ZoneParser.parse(result.json)
                    store.save(result.json, result.etag, now)
                    etag = result.etag
                    zones = parsed
                    hand(Sample.Zones(parsed, now))
                    log("Downloaded ${parsed.size} zones")
                }
                is UtmClient.Result.NotModified -> {
                    store.touch(etag, now)
                    zones?.let { hand(Sample.Zones(it, now)) }
                    log("Zones unchanged")
                }
            }
            synchronized(lock) {
                done = true
                failures = 0
                pending = null
            }
        } catch (e: Exception) {
            synchronized(lock) {
                if (!running) return
                failures++
                val delay = backoffMs(failures)
                log("Zone download failed ($failures), next try in ${delay / 1000} s: $e")
                pending = scheduler.schedule(delay) { fetch() }
            }
        }
    }

    private fun hand(sample: Sample) {
        if (isRunning) sink(sample)
    }

    private class ExecutorScheduler : Scheduler {
        private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

        override fun schedule(delayMs: Long, task: () -> Unit): Cancellable {
            val future = executor.schedule(task, delayMs, TimeUnit.MILLISECONDS)
            return object : Cancellable {
                override fun cancel() {
                    future.cancel(false)
                }
            }
        }

        override fun shutdown() {
            executor.shutdownNow()
        }
    }

    companion object {
        private const val TAG = "Zones"
        private const val FIRST_RETRY_MS = 30_000L
        private const val MAX_RETRY_MS = 30 * 60_000L

        /** Wait before the next try after [failures] failures in a row: 30 s, doubling, at most 30 min. */
        fun backoffMs(failures: Int): Long {
            var delay = FIRST_RETRY_MS
            repeat((failures - 1).coerceIn(0, 20)) { delay *= 2 }
            return minOf(delay, MAX_RETRY_MS)
        }
    }
}
