package crazydude.com.telemetry.ingestion

import crazydude.com.telemetry.api.Fr24Client
import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Aircraft
import crazydude.com.telemetry.operation.TrafficSource
import crazydude.com.telemetry.proto.fr24.Flight
import crazydude.com.telemetry.proto.fr24.LocationBoundaries
import crazydude.com.telemetry.utils.GeoUtils
import kotlin.math.roundToInt

/** FlightRadar24's aircraft, as the flight operation knows them. */
object Fr24Source {

    private const val FEET_TO_METERS = 0.3048
    private const val KNOTS_TO_KMH = 1.852
    private const val FPM_TO_MS = 0.00508

    /** Throws an exception when the fetch fails. */
    fun fetch(client: Fr24Client, pilot: Position, radiusM: Double, ceilingM: Int): List<Aircraft> =
        client.fetchLiveFeed(boundingBox(pilot, radiusM), ceilingM).mapNotNull { toAircraft(it, ceilingM) }

    /** null for aircraft on the ground or above [ceilingM]. */
    fun toAircraft(flight: Flight, ceilingM: Int): Aircraft? {
        if (flight.onGround) return null
        val altMeters = (flight.alt * FEET_TO_METERS).roundToInt()
        if (altMeters > ceilingM) return null
        val extra = flight.extraInfo
        return Aircraft(
            id = "fr24:${flight.flightid}",
            lat = flight.lat,
            lon = flight.lon,
            altMeters = altMeters,
            speedKmh = (flight.speed * KNOTS_TO_KMH).roundToInt(),
            track = flight.track,
            callsign = flight.callsign,
            flightNumber = extra?.flight ?: "",
            registration = extra?.reg ?: "",
            aircraftType = extra?.type ?: "",
            route = buildString {
                val r = extra?.route
                if (r != null) {
                    if (r.from.isNotEmpty()) append(r.from)
                    if (r.to.isNotEmpty()) {
                        if (isNotEmpty()) append(" → ")
                        append(r.to)
                    }
                }
            },
            onGround = flight.onGround,
            vspeedMs = (extra?.vspeed ?: 0) * FPM_TO_MS.toFloat(),
            sources = setOf(TrafficSource.FR24),
            fixTimeS = flight.timestamp.toLong().takeIf { it > 0 }
        )
    }

    fun boundingBox(center: Position, radiusMeters: Double): LocationBoundaries {
        val north = GeoUtils.computeOffset(center.lat, center.lon, radiusMeters, 0.0)
        val south = GeoUtils.computeOffset(center.lat, center.lon, radiusMeters, 180.0)
        val east = GeoUtils.computeOffset(center.lat, center.lon, radiusMeters, 90.0)
        val west = GeoUtils.computeOffset(center.lat, center.lon, radiusMeters, 270.0)
        return LocationBoundaries.newBuilder()
            .setNorth(north.first.toFloat())
            .setSouth(south.first.toFloat())
            .setEast(east.second.toFloat())
            .setWest(west.second.toFloat())
            .build()
    }
}
