package crazydude.com.telemetry.ingestion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ZoneStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun nothingStoredYet() {
        assertNull(ZoneStore(File(folder.root, "utm")).load())
    }

    @Test
    fun keepsTheDocumentItsEtagAndTime() {
        val store = ZoneStore(File(folder.root, "utm"))
        store.save("{\"a\": 1}", "W/\"3e\"", 1234)
        val stored = ZoneStore(File(folder.root, "utm")).load()!!
        assertEquals("{\"a\": 1}", stored.json)
        assertEquals("W/\"3e\"", stored.etag)
        assertEquals(1234L, stored.fetchedAtMs)
    }

    @Test
    fun touchChangesOnlyTheTime() {
        val store = ZoneStore(folder.root)
        store.save("doc", null, 1)
        store.touch("e", 99)
        val stored = store.load()!!
        assertEquals("doc", stored.json)
        assertEquals("e", stored.etag)
        assertEquals(99L, stored.fetchedAtMs)
    }
}
