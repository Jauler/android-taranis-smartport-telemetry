package crazydude.com.telemetry.vectoring

import crazydude.com.telemetry.maps.Position
import kotlin.math.cos

/** Positions given in metres east and north of a point, for tests. */
object Local {
    private val origin = Position(54.9, 24.4)
    private const val METERS_PER_DEG = 6371009.0 * Math.PI / 180.0

    fun p(east: Double, north: Double) =
        Position(origin.lat + north / METERS_PER_DEG, origin.lon + east / (METERS_PER_DEG * cos(Math.toRadians(origin.lat))))

    fun plan(vararg eastNorth: Pair<Double, Double>): List<Position> = eastNorth.map { p(it.first, it.second) }
}
