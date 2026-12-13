package crazydude.com.telemetry.ingestion

import crazydude.com.telemetry.api.UtmClient
import crazydude.com.telemetry.operation.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ZoneSourceTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val good by lazy { javaClass.getResource("/utm/uas_sample.geojson")!!.readText() }
    private val samples = ArrayList<Sample.Zones>()
    private var now = 1_000_000L

    /** Runs nothing by itself: [runNext] runs the earliest task, as if its delay had passed. */
    private class ManualScheduler : ZoneSource.Scheduler {
        val tasks = ArrayList<Pair<Long, () -> Unit>>()
        override fun schedule(delayMs: Long, task: () -> Unit): ZoneSource.Cancellable {
            val entry = delayMs to task
            tasks.add(entry)
            return object : ZoneSource.Cancellable {
                override fun cancel() {
                    tasks.remove(entry)
                }
            }
        }
        override fun shutdown() {}
        fun runNext(): Long {
            val next = tasks.minBy { it.first }!!
            tasks.remove(next)
            next.second()
            return next.first
        }
    }

    /** Answers with what [answers] says, in order; an exception is thrown. */
    private class FakeClient(vararg answers: Any) : UtmClient("http://unused") {
        val queue = answers.toMutableList()
        val etags = ArrayList<String?>()
        override fun fetch(etag: String?): Result {
            etags.add(etag)
            val a = queue.removeAt(0)
            if (a is Exception) throw a
            return a as Result
        }
    }

    private val scheduler = ManualScheduler()
    private val store by lazy { ZoneStore(folder.root) }

    private fun source(client: UtmClient) =
        ZoneSource(store, { if (it is Sample.Zones) samples.add(it) }, client, scheduler, { now }, {})

    @Test
    fun downloadsStoresAndHandsOver() {
        val src = source(FakeClient(UtmClient.Result.Data(good, "\"v1\"")))
        src.start()
        scheduler.runNext()
        assertEquals(1, samples.size)
        assertEquals(7, samples[0].zones.size)
        assertEquals(now, samples[0].fetchedAtMs)
        val stored = store.load()!!
        assertEquals(good, stored.json)
        assertEquals("\"v1\"", stored.etag)
        assertTrue(scheduler.tasks.isEmpty())
    }

    @Test
    fun handsOverTheStoredCopyFirstAndAsksWithItsEtag() {
        store.save(good, "\"v1\"", 5)
        val client = FakeClient(IOException("offline"))
        source(client).start()
        scheduler.runNext()
        assertEquals(1, samples.size)
        assertEquals(5L, samples[0].fetchedAtMs)
        assertEquals(listOf<String?>("\"v1\""), client.etags)
    }

    @Test
    fun retriesWithExponentialBackoffUntilADownloadSucceeds() {
        val client = FakeClient(IOException("1"), IOException("2"), IOException("3"), UtmClient.Result.Data(good, null))
        source(client).start()
        scheduler.runNext()
        assertEquals(30_000L, scheduler.runNext())
        assertEquals(60_000L, scheduler.runNext())
        assertEquals(120_000L, scheduler.runNext())
        assertEquals(1, samples.size)
        assertTrue(scheduler.tasks.isEmpty())
    }

    @Test
    fun backoffIsCappedAtThirtyMinutes() {
        assertEquals(30_000L, ZoneSource.backoffMs(1))
        assertEquals(240_000L, ZoneSource.backoffMs(4))
        assertEquals(30 * 60_000L, ZoneSource.backoffMs(7))
        assertEquals(30 * 60_000L, ZoneSource.backoffMs(100))
    }

    @Test
    fun aBadDownloadNeitherReplacesTheStoredCopyNorIsHandedOver() {
        store.save(good, "\"v1\"", 5)
        source(FakeClient(UtmClient.Result.Data("<html>Just a moment...</html>", "\"x\""))).start()
        scheduler.runNext()
        assertEquals(1, samples.size)
        assertEquals(good, store.load()!!.json)
        assertEquals("\"v1\"", store.load()!!.etag)
        // and it is tried again
        assertEquals(1, scheduler.tasks.size)
    }

    @Test
    fun notModifiedKeepsTheZonesAndRenewsTheirTime() {
        store.save(good, "\"v1\"", 5)
        source(FakeClient(UtmClient.Result.NotModified)).start()
        scheduler.runNext()
        assertEquals(2, samples.size)
        assertTrue(samples[1].zones === samples[0].zones)
        assertEquals(now, samples[1].fetchedAtMs)
        assertEquals(now, store.load()!!.fetchedAtMs)
    }

    @Test
    fun theNetworkComingBackTriesAtOnce() {
        val src = source(FakeClient(IOException("offline"), UtmClient.Result.Data(good, null)))
        src.start()
        scheduler.runNext()
        assertEquals(30_000L, scheduler.tasks.single().first)
        src.onNetworkAvailable()
        assertEquals(0L, scheduler.tasks.single().first)
        scheduler.runNext()
        assertEquals(1, samples.size)
        // once done, the network changing again downloads nothing more
        src.onNetworkAvailable()
        assertTrue(scheduler.tasks.isEmpty())
    }

    @Test
    fun stopHandsOverNoZonesAndCancelsTheRetry() {
        val src = source(FakeClient(IOException("offline")))
        src.start()
        scheduler.runNext()
        src.stop()
        assertTrue(scheduler.tasks.isEmpty())
        assertTrue(samples.last().zones.isEmpty())
        assertNull(samples.last().fetchedAtMs)
    }
}
