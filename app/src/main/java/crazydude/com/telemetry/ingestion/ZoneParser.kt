package crazydude.com.telemetry.ingestion

import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Zone
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Reads the zones from the GeoJSON the Lithuanian UTM serves (utm/uas.geojson): a
 * FeatureCollection of Polygon and MultiPolygon features with ED-269 style properties.
 */
object ZoneParser {

    /** The zones of the document; throws if it is not a FeatureCollection. */
    fun parse(json: String): List<Zone> {
        val root = JSONObject(json)
        require(root.optString("type") == "FeatureCollection") { "not a FeatureCollection" }
        val features = root.getJSONArray("features")
        val zones = ArrayList<Zone>(features.length())
        for (i in 0 until features.length()) {
            val feature = features.optJSONObject(i) ?: continue
            parseFeature(feature)?.let { zones.add(it) }
        }
        return zones
    }

    private fun parseFeature(feature: JSONObject): Zone? {
        val props = feature.optJSONObject("properties") ?: return null
        if (props.optBoolean("hidden", false)) return null
        val polygons = parseGeometry(feature.optJSONObject("geometry") ?: return null)
        if (polygons.isEmpty() || coversTheWorld(polygons)) return null
        val applicability = props.optJSONArray("applicability")?.optJSONObject(0)
        val permanent = applicability == null || applicability.optString("permanent", "YES") == "YES"
        val extended = props.optJSONObject("extendedProperties")
        val colors = extended?.optJSONObject("color")
        return Zone(
            id = props.optString("identifier"),
            name = props.optString("name").ifEmpty { props.optString("identifier") },
            restriction = Zone.Restriction.parse(props.optString("restriction")),
            reason = props.optStringOrEmpty("reason"),
            polygons = polygons,
            lower = props.optStringOrEmpty("lower"),
            upper = props.optStringOrEmpty("upper"),
            lowerMeters = props.optIntOrNull("lowerMeters"),
            upperMeters = props.optIntOrNull("upperMeters"),
            validFromMs = if (permanent) null else parseTime(applicability?.optStringOrEmpty("startDateTime")),
            validToMs = if (permanent) null else parseTime(applicability?.optStringOrEmpty("endDateTime")),
            fillColor = parseColor(colors?.optStringOrEmpty("fill")) ?: parseColor(props.optStringOrEmpty("fillColor")),
            strokeColor = parseColor(colors?.optStringOrEmpty("stroke")) ?: parseColor(props.optStringOrEmpty("strokeColor")),
            message = stripHtml(englishMessage(extended) ?: props.optStringOrEmpty("message"))
        )
    }

    /**
     * "Outside Lithuania": the whole world with the country cut out. Left out: on the map it
     * tints all the neighbours, and abroad it would only repeat that the flight is not in Lithuania.
     */
    private fun coversTheWorld(polygons: List<List<List<Position>>>): Boolean =
        polygons.any { rings ->
            val outline = rings[0]
            outline.maxBy { it.lon }!!.lon - outline.minBy { it.lon }!!.lon >= 180.0 ||
                    outline.maxBy { it.lat }!!.lat - outline.minBy { it.lat }!!.lat >= 90.0
        }

    private fun parseGeometry(geometry: JSONObject): List<List<List<Position>>> {
        val coordinates = geometry.optJSONArray("coordinates") ?: return emptyList()
        return when (geometry.optString("type")) {
            "Polygon" -> listOf(parsePolygon(coordinates))
            "MultiPolygon" -> (0 until coordinates.length()).mapNotNull { coordinates.optJSONArray(it)?.let(::parsePolygon) }
            else -> emptyList()
        }.filter { it.isNotEmpty() && it[0].size >= 3 }
    }

    private fun parsePolygon(rings: JSONArray): List<List<Position>> =
        (0 until rings.length()).mapNotNull { r ->
            val ring = rings.optJSONArray(r) ?: return@mapNotNull null
            (0 until ring.length()).mapNotNull { p ->
                val point = ring.optJSONArray(p) ?: return@mapNotNull null
                // GeoJSON order: longitude, latitude
                Position(point.optDouble(1), point.optDouble(0))
            }
        }

    private fun englishMessage(extended: JSONObject?): String? {
        val messages = extended?.optJSONArray("localizedMessages") ?: return null
        for (i in 0 until messages.length()) {
            val m = messages.optJSONObject(i) ?: continue
            if (m.optString("language").startsWith("en")) return m.optStringOrEmpty("message")
        }
        return null
    }

    private fun stripHtml(text: String): String =
        text.replace(Regex("<[^>]*>"), "").replace("&nbsp;", " ").replace("&amp;", "&").trim()

    /** ISO 8601 UTC time ("2026-09-28T12:50:00.000Z"), or null. */
    fun parseTime(text: String?): Long? {
        if (text.isNullOrEmpty()) return null
        for (pattern in listOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")) {
            val format = SimpleDateFormat(pattern, Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            try {
                return format.parse(text)?.time
            } catch (e: Exception) {
            }
        }
        return null
    }

    /** "#RRGGBB", "#RRGGBBAA" (CSS order: alpha last) or "rgba(r,g,b,a)" to ARGB; null if neither. */
    fun parseColor(text: String?): Int? {
        if (text.isNullOrEmpty()) return null
        val s = text.trim()
        try {
            if (s.startsWith("#")) {
                val hex = s.substring(1)
                return when (hex.length) {
                    6 -> (0xFF shl 24) or hex.toInt(16)
                    8 -> {
                        val rgb = hex.substring(0, 6).toInt(16)
                        val alpha = hex.substring(6, 8).toInt(16)
                        (alpha shl 24) or rgb
                    }
                    else -> null
                }
            }
            val match = Regex("""rgba?\(([^)]*)\)""").find(s) ?: return null
            val parts = match.groupValues[1].split(",").map { it.trim() }
            if (parts.size < 3) return null
            val r = parts[0].toFloat().toInt()
            val g = parts[1].toFloat().toInt()
            val b = parts[2].toFloat().toInt()
            val a = if (parts.size > 3) (parts[3].toFloat() * 255).toInt() else 255
            return (a.coerceIn(0, 255) shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
        } catch (e: NumberFormatException) {
            return null
        }
    }

    private fun JSONObject.optStringOrEmpty(key: String): String =
        if (isNull(key)) "" else optString(key, "").let { if (it == "null") "" else it }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() }?.toInt() else null
}
