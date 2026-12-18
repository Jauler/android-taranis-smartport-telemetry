package crazydude.com.telemetry.logger

import crazydude.com.telemetry.logger.LogFiles.Rename
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogFilesTest {

    private val log = "2026-11-02 15-57-26.tlm"
    private val csv = "2026-11-02 15-57-26.csv"

    private fun rename(typed: String, vararg files: String) = LogFiles.rename(log, typed) { it in files }

    @Test
    fun theLogKeepsItsExtensionWhenNoneIsTyped() {
        assertEquals(Rename.To("Field test.tlm", "Field test.csv"), rename("Field test", log, csv))
    }

    @Test
    fun theExtensionTypedIsNotDoubled() {
        assertEquals(Rename.To("Field test.tlm", "Field test.csv"), rename("Field test.tlm", log, csv))
        assertEquals(Rename.To("Field test.tlm", "Field test.csv"), rename(" Field test.TLM ", log, csv))
    }

    @Test
    fun theLogAndItsCsvNeverGetTheSameName() {
        for (typed in listOf("Field test", "Field test.tlm", "Field test.csv", "Field.test", "a.b.c")) {
            val to = rename(typed, log, csv) as Rename.To
            assertTrue(typed, to.log != to.csv)
            assertTrue(typed, to.log.endsWith(".tlm"))
        }
    }

    @Test
    fun aDotInTheNameStays() {
        assertEquals(Rename.To("Juode 1.5 km.tlm", "Juode 1.5 km.csv"), rename("Juode 1.5 km", log, csv))
    }

    @Test
    fun anotherLogIsNotReplaced() {
        assertEquals(Rename.Refused("Other.tlm already exists"), rename("Other", log, csv, "Other.tlm"))
    }

    @Test
    fun anotherCsvIsNotReplaced() {
        assertEquals(Rename.Refused("Other.csv already exists"), rename("Other", log, csv, "Other.csv"))
        // without a CSV of its own, the log can take a name whose CSV exists
        assertEquals(Rename.To("Other.tlm", "Other.csv"), rename("Other", log, "Other.csv"))
    }

    @Test
    fun anEmptyNameOrAPathIsRefused() {
        assertEquals(Rename.Refused("Type a name"), rename("", log))
        assertEquals(Rename.Refused("Type a name"), rename("  .tlm", log))
        assertEquals(Rename.Refused("Type a name"), rename("..", log))
        assertEquals(Rename.Refused("A name cannot contain / or \\"), rename("../Other", log))
        assertEquals(Rename.Refused("A name cannot contain / or \\"), rename("a\\b", log))
    }

    @Test
    fun theSameNameIsNoRename() {
        assertEquals(Rename.Refused("The log already has this name"), rename("2026-11-02 15-57-26", log, csv))
    }

    @Test
    fun onlyTheLetterCaseCanChange() {
        // the storage does not tell the names apart: the log and its CSV "exist" under the new names
        val sameFiles = setOf("field test.tlm", "field test.csv")
        assertEquals(
            Rename.To("field TEST.tlm", "field TEST.csv"),
            LogFiles.rename("Field test.tlm", "field TEST") { it.toLowerCase() in sameFiles }
        )
    }

    @Test
    fun aLogWithoutExtensionKeepsItsCsvApart() {
        assertEquals(Rename.To("New", "New.csv"), LogFiles.rename("Field test", "New") { it == "Field test" })
        assertEquals("Field test.csv", LogFiles.csvOf("Field test"))
    }

    @Test
    fun exportsNeverTakeTheLogsName() {
        assertEquals("2026-11-02 15-57-26.gpx", LogFiles.withExtension(log, ".gpx"))
        assertEquals("Field test.kml", LogFiles.withExtension("Field test", ".kml"))
    }
}
