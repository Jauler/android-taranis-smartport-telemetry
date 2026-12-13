package crazydude.com.telemetry.operation

import crazydude.com.telemetry.maps.Position

/**
 * A UAS geographical zone (a drone no-fly or restricted zone), as the Lithuanian UTM
 * (utm.ans.lt) publishes it, or an aerodrome traffic zone with its safety distance ([AtzList]).
 */
data class Zone(
    val id: String,
    val name: String,
    val restriction: Restriction,
    val reason: String,
    /** Each polygon is a list of rings: the outline first, then its holes. */
    val polygons: List<List<List<Position>>>,
    /** Vertical limits as published, e.g. "SFC", "120 M AGL", "98 FT AGL". */
    val lower: String,
    val upper: String,
    val lowerMeters: Int?,
    val upperMeters: Int?,
    /** Validity of a temporary zone; null: no limit on that side (a permanent zone has neither). */
    val validFromMs: Long?,
    val validToMs: Long?,
    /** ARGB colours the UTM map uses; null: none given. */
    val fillColor: Int?,
    val strokeColor: Int?,
    val message: String,
    /** An ATZ: its centre and the radius of the circle drawn and warned of around it. */
    val centre: Position? = null,
    val radiusKm: Int? = null
) {
    enum class Restriction(val warns: Boolean, val severity: Int) {
        PROHIBITED(true, 2),
        REQ_AUTHORISATION(true, 1),
        CONDITIONAL(true, 1),
        /** Aerodrome traffic zone: not from the UTM, never parsed from it. */
        ATZ(true, 1),
        NO_RESTRICTION(false, 0);

        companion object {
            fun parse(text: String): Restriction = values().firstOrNull { it.name == text && it != ATZ } ?: CONDITIONAL
        }
    }

    private val south: Double
    private val north: Double
    private val west: Double
    private val east: Double

    init {
        var s = Double.MAX_VALUE
        var n = -Double.MAX_VALUE
        var w = Double.MAX_VALUE
        var e = -Double.MAX_VALUE
        for (polygon in polygons) {
            for (p in polygon.firstOrNull() ?: continue) {
                if (p.lat < s) s = p.lat
                if (p.lat > n) n = p.lat
                if (p.lon < w) w = p.lon
                if (p.lon > e) e = p.lon
            }
        }
        south = s; north = n; west = w; east = e
    }

    fun activeAt(nowMs: Long): Boolean =
        (validFromMs == null || nowMs >= validFromMs) && (validToMs == null || nowMs < validToMs)

    /** Whether the point is inside the zone's horizontal outline (holes excluded). */
    fun contains(lat: Double, lon: Double): Boolean {
        if (lat < south || lat > north || lon < west || lon > east) return false
        return polygons.any { rings ->
            rings.isNotEmpty() && inRing(rings[0], lat, lon) && rings.drop(1).none { inRing(it, lat, lon) }
        }
    }

    companion object {
        /** Even-odd ray casting; the ring may or may not repeat its first point at the end. */
        fun inRing(ring: List<Position>, lat: Double, lon: Double): Boolean {
            var inside = false
            var j = ring.size - 1
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[j]
                if ((a.lat > lat) != (b.lat > lat) &&
                    lon < (b.lon - a.lon) * (lat - a.lat) / (b.lat - a.lat) + a.lon
                ) {
                    inside = !inside
                }
                j = i
            }
            return inside
        }
    }
}
