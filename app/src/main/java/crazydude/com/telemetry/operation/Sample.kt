package crazydude.com.telemetry.operation

import crazydude.com.telemetry.manager.FlightPlanManager
import crazydude.com.telemetry.manager.TerrainMonitor
import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.protocol.decoder.DataDecoder
import crazydude.com.telemetry.vectoring.VectoringConfig

/**
 * What Ingestion hands to the [FlightOperation]: typed, and whole. A telemetry frame arrives as
 * one sample with all of its values, so that nothing sees a new latitude with an old longitude.
 */
sealed class Sample {

    /** The values of one telemetry frame (or of one replay step); null: not in this frame. */
    data class Telemetry(val frame: TelemetryFrame) : Sample()

    /** Positions of a replay step, in order; [replace]: they start the track anew. */
    data class Track(val positions: List<Position>, val replace: Boolean) : Sample()

    /** The decoder started over: a replay is played again from its start. */
    object Restart : Sample()

    /** The state of the link, as Ingestion sees it. */
    data class Link(val status: LinkStatus) : Sample()

    /** The protocol found in the link's bytes. */
    data class Protocol(val name: String) : Sample()

    /** The aircraft around the pilot from one source: a successful fetch, even when there are none. */
    data class Traffic(val source: TrafficSource, val aircraft: List<Aircraft>) : Sample()

    /** A traffic source was started or stopped (switched off, not set up). */
    data class TrafficFeed(val source: TrafficSource, val running: Boolean) : Sample()

    /** The drone zones (utm.ans.lt) and when they were downloaded; none: switched off or never got. */
    data class Zones(val zones: List<Zone>, val fetchedAtMs: Long?) : Sample()

    /** The aerodrome traffic zones, as circles of the safety distance; none: switched off. */
    data class Atz(val zones: List<Zone>) : Sample()

    /** Where the pilot (the phone) is; null: not known. */
    data class PilotPosition(val position: Position?) : Sample()

    /** Flight plans loaded from the configuration. */
    data class FlightPlans(val plans: List<FlightPlanManager.FlightPlan>) : Sample()

    /** The terrain readouts calculated for the flight. */
    data class Terrain(val state: TerrainMonitor.State) : Sample()

    /** Once a second, so that monitors notice what does not arrive. */
    data class Heartbeat(val nowMs: Long) : Sample()

    /** The vectoring settings, and the active plan. */
    data class Vectoring(val config: VectoringConfig) : Sample()
}

enum class LinkStatus {
    /** A connection was made. */
    CONNECTED,
    /** A connection could not be made. */
    FAILED,
    /** The link was lost (not by the user). */
    LOST,
    /** The user disconnected. */
    DISCONNECTED
}

/** Flight mode as the telemetry reports it. */
data class FlyMode(
    val armed: Boolean,
    val heading: Boolean,
    val mode1: DataDecoder.Companion.FlyMode?,
    val mode2: DataDecoder.Companion.FlyMode?
)

/** The values of one frame. Every value is optional: a frame carries only some of them. */
data class TelemetryFrame(
    val rssi: Int? = null,
    val upLq: Int? = null,
    val dnLq: Int? = null,
    val elrsMode: Int? = null,
    val upSnr: Int? = null,
    val dnSnr: Int? = null,
    val antenna: Int? = null,
    val power: Int? = null,
    val rssiDbm1: Int? = null,
    val rssiDbm2: Int? = null,
    val rssiDbmd: Int? = null,
    val voltage: Float? = null,
    val cellVoltage: Float? = null,
    /** Battery or cell voltage, which one depends on the flight controller's settings. */
    val vbatOrCell: Float? = null,
    val current: Float? = null,
    val fuel: Int? = null,
    val speed: Float? = null,
    val airSpeed: Float? = null,
    val vSpeed: Float? = null,
    val altitude: Float? = null,
    val gpsAltitude: Float? = null,
    val distance: Int? = null,
    val throttle: Int? = null,
    val satellites: Int? = null,
    val gpsFix: Boolean? = null,
    val position: Position? = null,
    val heading: Float? = null,
    val roll: Float? = null,
    val pitch: Float? = null,
    val rcChannels: IntArray? = null,
    val statusText: String? = null,
    val flyMode: FlyMode? = null,
    /** Bytes received for this frame (telemetry rate). */
    val bytes: Int = 0
)

/** Where the aircraft around the pilot come from. */
enum class TrafficSource(val displayName: String) {
    FR24("FlightRadar24"),
    HTTPS("HTTPS source")
}

/** An aircraft around the pilot, as one source reports it, or merged from both ([TrafficMerger]). */
data class Aircraft(
    /** The same from update to update; it names the source too, so two sources never share one. */
    val id: String,
    val lat: Float,
    val lon: Float,
    /** null: not known. */
    val altMeters: Int?,
    val speedKmh: Int?,
    val track: Int?,
    val callsign: String,
    val flightNumber: String,
    val registration: String,
    val aircraftType: String,
    val route: String,
    val onGround: Boolean,
    val vspeedMs: Float,
    /** The sources which report it now. */
    val sources: Set<TrafficSource>,
    /** When it was at this position, Unix seconds; null: not known. */
    val fixTimeS: Long? = null,
    /** How far off the position may be; null: not known. */
    val accuracyM: Float? = null
) {
    val displayName: String
        get() = callsign.ifEmpty { flightNumber.ifEmpty { registration.ifEmpty { "Unknown" } } }
}
