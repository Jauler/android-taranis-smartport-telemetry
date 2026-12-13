package crazydude.com.telemetry.output

import android.content.Context
import android.media.AudioManager
import android.media.SoundPool
import android.speech.tts.TextToSpeech
import crazydude.com.telemetry.R
import crazydude.com.telemetry.manager.PreferenceManager
import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.Zone

/**
 * Says and sounds what the flight operation raises, with or without a screen: connection sounds
 * (if voice messages are on in the settings), spoken traffic warnings and spoken zone warnings
 * (if on in the settings).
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

    fun onEvent(event: Event) {
        when (event) {
            is Event.Connected -> sound(connected)
            is Event.LinkLost, is Event.Disconnected -> sound(disconnected)
            is Event.ConnectionFailed -> sound(failed)
            is Event.Reconnecting -> sound(reconnecting)
            is Event.TrafficWarning -> if (ttsReady) {
                tts.speak(spokenWarning(event), TextToSpeech.QUEUE_ADD, null, "fr24_warning_${event.aircraft.flightId}")
            }
            is Event.ZoneWarning -> if (ttsReady && preferenceManager.isUtmZonesTtsEnabled()) {
                tts.speak(spokenZoneWarning(event.zone), TextToSpeech.QUEUE_ADD, null, "zone_warning_${event.zone.id}")
            }
            is Event.ProtocolDetected -> {}
        }
    }

    private fun sound(id: Int) {
        if (preferenceManager.getConnectionVoiceMessagesEnabled()) soundPool.play(id, 1f, 1f, 0, 0, 1f)
    }

    fun release() {
        tts.shutdown()
        soundPool.release()
    }

    companion object {
        fun spokenWarning(w: Event.TrafficWarning): String =
            "Traffic, ${direction(w.bearingDeg, SPOKEN)}, ${"%.1f".format(w.distanceMeters / 1000.0)} kilometers, " +
                    "altitude ${w.aircraft.altMeters} meters"

        fun shortWarning(w: Event.TrafficWarning): String =
            "TRAFFIC: ${w.aircraft.displayName} ${"%.1f".format(w.distanceMeters / 1000.0)}km " +
                    "${direction(w.bearingDeg, CARDINAL)}, alt ${w.aircraft.altMeters}m"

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
