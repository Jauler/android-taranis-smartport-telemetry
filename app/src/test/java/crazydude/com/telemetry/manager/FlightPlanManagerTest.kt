package crazydude.com.telemetry.manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FlightPlanManagerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dir: File by lazy { File(folder.root, "flight_plans") }
    private val manager by lazy { FlightPlanManager(dir) }
    private val index: File get() = File(dir, "plans_index.json")

    private fun import(name: String, vararg points: Pair<Double, Double>) =
        manager.importFromCsv(points.joinToString("\n") { "${it.first},${it.second}" }.byteInputStream(), name)

    @Test
    fun aPlanImportedIsReadBack() {
        assertNotNull(import("River.csv", 54.90 to 24.40, 54.95 to 24.40))
        val plans = manager.getPlans()
        assertEquals(1, plans.size)
        assertEquals("River", plans[0].name)
        assertEquals(2, plans[0].waypoints.size)
        assertEquals(54.95, plans[0].waypoints[1].lat, 1e-9)
    }

    @Test
    fun noIndexIsNoPlans() {
        assertTrue(manager.getPlans().isEmpty())
    }

    @Test
    fun aHalfWrittenIndexIsNoPlansAndIsKeptAside() {
        import("River.csv", 54.90 to 24.40, 54.95 to 24.40)
        val text = index.readText()
        index.writeText(text.substring(0, text.length / 2))

        assertTrue(manager.getPlans().isEmpty())
        assertFalse(index.exists())
        assertEquals(text.substring(0, text.length / 2), File(dir, "plans_index.unreadable.json").readText())

        // the plans can be made again
        import("Lake.csv", 54.0 to 24.0, 54.1 to 24.1)
        assertEquals(listOf("Lake"), manager.getPlans().map { it.name })
    }

    @Test
    fun anEmptyIndexIsNoPlans() {
        dir.mkdirs()
        index.writeText("")
        assertTrue(manager.getPlans().isEmpty())
    }

    @Test
    fun aPlanThatCannotBeReadIsLeftOut() {
        dir.mkdirs()
        index.writeText(
            """[{"id":"1","name":"Broken"},""" +
                """{"id":"2","name":"Good","waypoints":[{"lat":54.0,"lon":24.0},{"lat":54.1,"lon":24.1}]}]"""
        )
        assertEquals(listOf("Good"), manager.getPlans().map { it.name })
    }

    @Test
    fun aSaveLeavesNoTemporaryFile() {
        import("River.csv", 54.90 to 24.40, 54.95 to 24.40)
        manager.renamePlan(manager.getPlans()[0].id, "Stream")
        assertEquals(listOf("Stream"), manager.getPlans().map { it.name })
        assertEquals(listOf("plans_index.json"), dir.list()!!.toList())
    }
}
