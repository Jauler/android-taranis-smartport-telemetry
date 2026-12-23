package crazydude.com.telemetry.operation

import crazydude.com.telemetry.maps.Position

object TestData {
    val home = Position(54.9226, 24.4711)

    fun aircraft(id: Int, lat: Double = 54.95, lon: Double = 24.50, altMeters: Int = 600, onGround: Boolean = false) =
        Aircraft("fr24:$id", lat.toFloat(), lon.toFloat(), altMeters, 400, 90, "CS$id", "FN$id", "REG$id", "A320", "VNO → RIX", onGround, 0f, setOf(TrafficSource.FR24))

    /** A square zone of 2 * [halfDeg] degrees around the point. */
    fun zone(
        id: String,
        lat: Double = home.lat,
        lon: Double = home.lon,
        halfDeg: Double = 0.01,
        restriction: Zone.Restriction = Zone.Restriction.REQ_AUTHORISATION,
        validFromMs: Long? = null,
        validToMs: Long? = null
    ) = Zone(
        id, id, restriction, "Air traffic",
        listOf(listOf(listOf(
            Position(lat - halfDeg, lon - halfDeg), Position(lat - halfDeg, lon + halfDeg),
            Position(lat + halfDeg, lon + halfDeg), Position(lat + halfDeg, lon - halfDeg)
        ))),
        "SFC", "120 M AGL", 0, 120, validFromMs, validToMs, null, null, ""
    )
}
