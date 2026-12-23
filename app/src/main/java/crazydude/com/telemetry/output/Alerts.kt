package crazydude.com.telemetry.output

import android.content.Context
import android.media.AudioManager
import android.media.SoundPool
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import crazydude.com.telemetry.BuildConfig
import crazydude.com.telemetry.R
import crazydude.com.telemetry.manager.PreferenceManager
import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.TrafficSource
import crazydude.com.telemetry.operation.Zone
import crazydude.com.telemetry.vectoring.VectorCue

/**
 * Says and sounds what the flight operation raises, with or without a screen: connection sounds
 * (if voice messages are on in the settings), spoken traffic warnings, traffic data lost and
 * restored during a flight, spoken zone warnings and
 * vectoring (if on in the settings).
 *
 * Everything is said in the order it comes, and nothing is dropped: a vectoring heading that
 * comes while something else is being said follows it (a heading lost behind an announcement
 * left the pilot without one for half a minute).
 *
 * Debug builds log what is said, and when it starts and ends (tag "Alerts").
 */
class Alerts(context: Context, private val preferenceManager: PreferenceManager) {

    private val soundPool = SoundPool(5, AudioManager.STREAM_NOTIFICATION, 0)
    private val connected = soundPool.load(context, R.raw.connected, 1)
    private val disconnected = soundPool.load(context, R.raw.disconnected, 1)
    private val failed = soundPool.load(context, R.raw.connection_failed, 1)
    private val reconnecting = soundPool.load(context, R.raw.reconnecting, 1)

    @Volatile
    private var ttsReady = false
    private val tts = TextToSpeech(context.applicationContext) { status -> ttsReady = status == TextToSpeech.SUCCESS }
    private var utterances = 0

    init {
        if (BuildConfig.DEBUG) {
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { Log.d(TAG, "start $id") }
                override fun onDone(id: String?) { Log.d(TAG, "done $id") }
                @Suppress("OverridingDeprecatedMember")
                override fun onError(id: String?) { Log.d(TAG, "error $id") }
            })
        }
    }

    fun onEvent(event: Event) {
        when (event) {
            is Event.Connected -> sound(connected)
            is Event.LinkLost, is Event.Disconnected -> sound(disconnected)
            is Event.ConnectionFailed -> sound(failed)
            is Event.Reconnecting -> sound(reconnecting)
            is Event.TrafficWarning -> if (ttsReady) {
                say(spokenWarning(event), "traffic_warning_${event.aircraft.id}")
            }
            is Event.TrafficLost -> if (ttsReady && event.inFlight) say(trafficLost(event), "traffic_lost")
            is Event.TrafficRestored -> if (ttsReady && event.inFlight) say(trafficRestored(event), "traffic_restored")
            is Event.ZoneWarning -> if (ttsReady && preferenceManager.isUtmZonesTtsEnabled()) {
                say(spokenZoneWarning(event.zone), "zone_warning_${event.zone.id}")
            }
            is Event.Vector -> if (ttsReady && preferenceManager.isVectoringTtsEnabled()) {
                say(spokenVector(event.cue), "vector")
            }
            is Event.ProtocolDetected -> {}
        }
    }

    /** Says [text] after whatever is being said (debug builds try out wordings with it). */
    fun say(text: String, id: String = "say") {
        val utterance = "$id#${++utterances}"
        if (BuildConfig.DEBUG) Log.d(TAG, "queue $utterance: $text")
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, utterance)
    }

    private fun sound(id: Int) {
        if (preferenceManager.getConnectionVoiceMessagesEnabled()) soundPool.play(id, 1f, 1f, 0, 0, 1f)
    }

    fun release() {
        tts.shutdown()
        soundPool.release()
    }

    companion object {
        private const val TAG = "Alerts"

        fun spokenWarning(w: Event.TrafficWarning): String =
            "Traffic, ${direction(w.bearingDeg, SPOKEN)}, ${"%.1f".format(w.distanceMeters / 1000.0)} kilometers, " +
                    (w.aircraft.altMeters?.let { "altitude $it meters" } ?: "altitude unknown")

        fun shortWarning(w: Event.TrafficWarning): String =
            "TRAFFIC: ${w.aircraft.displayName} ${"%.1f".format(w.distanceMeters / 1000.0)}km " +
                    "${direction(w.bearingDeg, CARDINAL)}, alt ${w.aircraft.altMeters?.let { "${it}m" } ?: "unknown"}"

        /** Said and shown alike. */
        fun trafficLost(e: Event.TrafficLost): String = "Traffic data lost" + names(e.sources, e.all && e.sources.size > 1)

        fun trafficRestored(e: Event.TrafficRestored): String = "Traffic data restored" + names(e.sources, e.all)

        private fun names(sources: Set<TrafficSource>, all: Boolean): String =
            if (all) "" else ", " + sources.joinToString(" and ") { it.displayName }

        fun spokenZoneWarning(zone: Zone): String {
            val kind = when (zone.restriction) {
                Zone.Restriction.PROHIBITED -> "Prohibited zone"
                Zone.Restriction.ATZ -> "Aerodrome zone"
                else -> "Authorisation zone"
            }
            val within = zone.radiusKm?.let { ", within $it kilometers" } ?: ""
            return "$kind, ${spokenName(zone.name)}$within, from ${spokenHeight(zone.lower, zone.lowerMeters)} " +
                    "to ${spokenHeight(zone.upper, zone.upperMeters)}"
        }

        fun shortZoneWarning(zone: Zone): String {
            val kind = when (zone.restriction) {
                Zone.Restriction.PROHIBITED -> "PROHIBITED ZONE"
                Zone.Restriction.ATZ -> "ATZ ${zone.radiusKm ?: "?"} km"
                else -> "AUTHORISATION ZONE"
            }
            val name = if (zone.restriction == Zone.Restriction.ATZ) "${zone.name} (${zone.id})" else zone.name
            return "$kind: $name, ${shortHeight(zone.lower, zone.lowerMeters)} - ${shortHeight(zone.upper, zone.upperMeters)}"
        }

        /** The distance left along the route is not said: the toast and the map show it. */
        fun spokenVector(cue: VectorCue): String = when (cue) {
            is VectorCue.Heading -> "Heading ${spokenHeading(cue.headingDeg)}" + (cue.offLineM?.let { ", route ${spokenDistance(it)}" } ?: "") +
                spokenLineOfSight(cue.losAltitudeM)
            is VectorCue.Reassurance ->
                (if (cue.offLineM == null) "On route, heading ${spokenHeading(cue.headingDeg)}"
                else "Heading ${spokenHeading(cue.headingDeg)}, route ${spokenDistance(cue.offLineM)}") +
                    spokenLineOfSight(cue.losAltitudeM)
            is VectorCue.Armed -> "Armed, following ${cue.planName}"
            is VectorCue.Returning -> "Returning along route"
            is VectorCue.Resuming -> "Resuming route"
            VectorCue.RouteComplete -> "Route complete"
            VectorCue.RouteStart -> "Route start"
            VectorCue.NoPosition -> "No position"
        }

        fun shortVector(cue: VectorCue): String = when (cue) {
            // the line of sight is not shown: the map has its own readout of it
            is VectorCue.Heading -> shortHeading(cue.headingDeg) + (cue.offLineM?.let { " · route ${shortDistance(it)}" } ?: "")
            is VectorCue.Reassurance ->
                (if (cue.offLineM == null) "On route · " else "") + shortHeading(cue.headingDeg) +
                    (cue.offLineM?.let { " · route ${shortDistance(it)}" } ?: "") + " · ${shortDistance(cue.leftM)}"
            is VectorCue.Armed -> "Armed · ${cue.planName}"
            is VectorCue.Returning -> "Returning · ${shortDistance(cue.leftM)}"
            is VectorCue.Resuming -> "Resuming route"
            VectorCue.RouteComplete -> "Route complete"
            VectorCue.RouteStart -> "Route start"
            VectorCue.NoPosition -> "No position"
        }

        private val DIGITS = arrayOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")

        /** 45: "zero four five". */
        private fun spokenHeading(deg: Int): String = String.format(java.util.Locale.US, "%03d", deg).map { DIGITS[it - '0'] }.joinToString(" ")

        fun shortHeading(deg: Int): String = String.format(java.util.Locale.US, "HDG %03d°", deg)

        /** Up to the next 10 m: it is the least altitude to fly at. */
        private fun lineOfSightTens(m: Int): Int = Math.ceil(m / 10.0).toInt() * 10

        /**
         * ", arlos 130": RLOS (radio line of sight) written to be read as one word, not spelled
         * out letter by letter; always metres, so without a unit, to keep it short. Nothing if
         * not known.
         */
        private fun spokenLineOfSight(m: Int?): String {
            if (m == null) return ""
            val tens = lineOfSightTens(m)
            return ", arlos ${if (tens < 0) "minus ${-tens}" else "$tens"}"
        }

        /** Below a kilometre to 50 m; below 10 km to 100 m. */
        fun spokenDistance(m: Int): String = when {
            m < 950 -> "${maxOf(50, (m + 25) / 50 * 50)} meters"
            m < 9950 -> String.format(java.util.Locale.US, "%.1f kilometers", m / 1000.0)
            else -> "${(m + 500) / 1000} kilometers"
        }

        fun shortDistance(m: Int): String = when {
            m < 950 -> "${maxOf(50, (m + 25) / 50 * 50)} m"
            m < 9950 -> String.format(java.util.Locale.US, "%.1f km", m / 1000.0)
            else -> "${(m + 500) / 1000} km"
        }

        /** "120 M AGL", "98 FT AGL", "2500 FT MSL": the number and its unit as published. */
        private val HEIGHT = Regex("(\\d+)\\s*(FT|M)\\b")

        /** "SFC" or 0 m: the surface; otherwise the height in the unit published, with its reference. */
        private fun spokenHeight(text: String, meters: Int?): String {
            if (isSurface(text, meters)) return "surface"
            val match = HEIGHT.find(text.toUpperCase(java.util.Locale.US))
            val value = when {
                match != null -> "${match.groupValues[1]} ${if (match.groupValues[2] == "FT") "feet" else "meters"}"
                meters != null -> "$meters meters"
                else -> return text
            }
            return "$value${reference(text)?.let { " $it" } ?: ""}"
        }

        private fun shortHeight(text: String, meters: Int?): String {
            if (isSurface(text, meters)) return "SFC"
            val match = HEIGHT.find(text.toUpperCase(java.util.Locale.US))
            val value = when {
                match != null -> "${match.groupValues[1]}${if (match.groupValues[2] == "FT") "ft" else "m"}"
                meters != null -> "${meters}m"
                else -> return text
            }
            return "$value${shortReference(text)?.let { " $it" } ?: ""}"
        }

        private fun isSurface(text: String, meters: Int?): Boolean {
            val t = text.trim().toUpperCase(java.util.Locale.US)
            return t == "SFC" || t == "GND" || (t.isEmpty() && meters == 0)
        }

        private fun reference(text: String): String? = when (shortReference(text)) {
            "AGL" -> "above ground"
            "AMSL" -> "above sea level"
            else -> null
        }

        private fun shortReference(text: String): String? {
            val t = text.toUpperCase(java.util.Locale.US)
            return when {
                t.contains("AGL") -> "AGL"
                t.contains("MSL") -> "AMSL"
                else -> null
            }
        }

        /** Codes such as "URVI01" are spelled out, and their digits read one by one. */
        private fun spokenName(name: String): String =
            if (name.isNotEmpty() && name.none { it.isLowerCase() } && !name.contains(' ')) name.toCharArray().joinToString(" ")
            else name

        private val CARDINAL = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        private val SPOKEN = arrayOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")

        private fun direction(deg: Double, names: Array<String>): String = names[((deg + 22.5) / 45.0).toInt() % 8]
    }
}
