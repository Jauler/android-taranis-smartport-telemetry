package crazydude.com.telemetry.manager

import android.content.Context
import crazydude.com.telemetry.maps.Position
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader

/**
 * The flight plans, kept in one index file in [plansDir].
 *
 * The index is replaced in one step when it is saved, so a phone that dies during a save leaves
 * the old index or the new one, never half of one.
 */
class FlightPlanManager(private val plansDir: File) {

    constructor(context: Context) : this(File(context.filesDir, PLANS_DIR))

    companion object {
        private const val PLANS_DIR = "flight_plans"
        private const val INDEX_FILE = "plans_index.json"
        /** An index that could not be read is moved here, so that the next save does not destroy it. */
        private const val UNREADABLE_INDEX_FILE = "plans_index.unreadable.json"
        private const val DEFAULT_COLOR = 0x664488FF.toInt() // semi-transparent blue
    }

    data class FlightPlan(
        val id: String,
        var name: String,
        val waypoints: List<Position>,
        var color: Int = DEFAULT_COLOR,
        var visible: Boolean = true
    )

    private fun getPlansDir(): File {
        if (!plansDir.exists()) plansDir.mkdirs()
        return plansDir
    }

    private fun getIndexFile(): File {
        return File(getPlansDir(), INDEX_FILE)
    }

    /**
     * The plans saved. An index that cannot be read (written by an older version that could
     * leave it half written) gives no plans, and is moved aside; a plan that cannot be read is
     * left out.
     */
    fun getPlans(): List<FlightPlan> {
        val indexFile = getIndexFile()
        if (!indexFile.exists()) return emptyList()

        val json = try {
            JSONArray(indexFile.readText())
        } catch (e: Exception) {
            indexFile.renameTo(File(getPlansDir(), UNREADABLE_INDEX_FILE))
            return emptyList()
        }
        val plans = mutableListOf<FlightPlan>()
        for (i in 0 until json.length()) {
            try {
                plans.add(parsePlan(json.getJSONObject(i)))
            } catch (e: Exception) {
            }
        }
        return plans
    }

    private fun parsePlan(obj: JSONObject): FlightPlan {
        val id = obj.getString("id")
        val name = obj.getString("name")
        val color = obj.optInt("color", DEFAULT_COLOR)
        val visible = obj.optBoolean("visible", true)
        val waypointsArray = obj.getJSONArray("waypoints")
        val waypoints = mutableListOf<Position>()
        for (j in 0 until waypointsArray.length()) {
            val wp = waypointsArray.getJSONObject(j)
            waypoints.add(Position(wp.getDouble("lat"), wp.getDouble("lon")))
        }
        return FlightPlan(id, name, waypoints, color, visible)
    }

    private fun savePlans(plans: List<FlightPlan>) {
        val json = JSONArray()
        for (plan in plans) {
            val obj = JSONObject()
            obj.put("id", plan.id)
            obj.put("name", plan.name)
            obj.put("color", plan.color)
            obj.put("visible", plan.visible)
            val waypointsArray = JSONArray()
            for (wp in plan.waypoints) {
                val wpObj = JSONObject()
                wpObj.put("lat", wp.lat)
                wpObj.put("lon", wp.lon)
                waypointsArray.put(wpObj)
            }
            obj.put("waypoints", waypointsArray)
            json.put(obj)
        }
        writeIndex(json.toString())
    }

    /** Writes a new index next to the old one, then puts it in its place. */
    private fun writeIndex(text: String) {
        val index = getIndexFile()
        val temp = File(getPlansDir(), "$INDEX_FILE.tmp")
        FileOutputStream(temp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (!temp.renameTo(index)) {
            temp.delete()
            throw IOException("cannot replace $index")
        }
    }

    fun importFromCsv(inputStream: InputStream, fileName: String): FlightPlan? {
        val waypoints = mutableListOf<Position>()
        val reader = BufferedReader(InputStreamReader(inputStream))
        reader.useLines { lines ->
            lines.forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty()) return@forEach
                val parts = trimmed.split(",")
                if (parts.size >= 2) {
                    val lat = parts[0].trim().toDoubleOrNull()
                    val lon = parts[1].trim().toDoubleOrNull()
                    if (lat != null && lon != null) {
                        waypoints.add(Position(lat, lon))
                    }
                }
            }
        }
        if (waypoints.size < 2) return null

        val name = fileName.substringAfterLast('/').substringAfterLast(':')
            .let { if (it.endsWith(".csv", true)) it.dropLast(4) else it }
            .trim()
            .ifEmpty { "Flight plan" }
        val id = System.currentTimeMillis().toString()
        val plan = FlightPlan(id, name, waypoints)

        val plans = getPlans().toMutableList()
        plans.add(plan)
        savePlans(plans)
        return plan
    }

    fun deletePlan(id: String) {
        val plans = getPlans().toMutableList()
        plans.removeAll { it.id == id }
        savePlans(plans)
    }

    fun renamePlan(id: String, name: String) {
        val plans = getPlans().toMutableList()
        plans.find { it.id == id }?.name = name
        savePlans(plans)
    }

    fun updatePlanColor(id: String, color: Int) {
        val plans = getPlans().toMutableList()
        plans.find { it.id == id }?.color = color
        savePlans(plans)
    }

    fun updatePlanVisibility(id: String, visible: Boolean) {
        val plans = getPlans().toMutableList()
        plans.find { it.id == id }?.visible = visible
        savePlans(plans)
    }
}
