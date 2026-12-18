package crazydude.com.telemetry.protocol.decoder

import android.util.Log
import crazydude.com.telemetry.protocol.Protocol

const val MAX_RSSI = -30
const val MIN_RSSI = -120

class CrsfDataDecoder(listener: Listener) : DataDecoder(listener) {

    private var newLatitude = false
    private var newLongitude = false
    private var latitude: Double = 0.0
    private var longitude: Double = 0.0
    private var rcChannels = IntArray(16) {1500};

    private fun sq(v : Int) : Int {
        return v*v;
    }

    init {
        this.restart()
    }
    override fun restart() {
        this.newLatitude = false
        this.newLongitude = false
        this.latitude = 0.0
        this.longitude = 0.0
        this.rcChannels = IntArray(16) { 1500 };
        this.listener.onDecoderRestart()
    }

    override fun decodeData(data: Protocol.Companion.TelemetryData) {
        var decoded = true
        when (data.telemetryType) {
            Protocol.VBAT -> {
                val value = data.data / 10f
                listener.onVBATData(value)
            }
            Protocol.CURRENT -> {
                val value = data.data / 10f
                listener.onCurrentData(value)
            }
            Protocol.GPS_ALTITUDE -> {
                val gps_altitude = data.data - 1000.0f
                listener.onAltitudeData(gps_altitude)
            }
            Protocol.GPS_LONGITUDE -> {
                longitude = data.data / 10000000.toDouble()
                newLongitude = true
            }
            Protocol.GPS_LATITUDE -> {
                latitude = data.data / 10000000.toDouble()
                newLatitude = true
            }
            Protocol.GPS_SATELLITES -> {
                val satellites = data.data
                listener.onGPSState(satellites, satellites > 6)
            }
            Protocol.HEADING -> {
                val heading = data.data / 100f
//                listener.onHeadingData(heading)
            }
            Protocol.ALTITUDE -> {
                val altitude = data.data - 1000f
                listener.onAltitudeData(altitude)
            }
            Protocol.GSPEED -> {
                val speed = data.data / 10f
                listener.onGSpeedData(speed)
            }
            Protocol.VSPEED -> {
                // cm/s, as EdgeTX reads it
                val speed = data.data / 100f
                listener.onVSpeedData(speed)
            }
            Protocol.RSSI -> {
                //data.data is RSSI in dbm, negative number like -76
                //convert RSSI to % like inav do with default MIN_RSSI, MAX_RSSI settings
                var v = (100 * sq(MAX_RSSI - MIN_RSSI) - (100 * sq(MAX_RSSI  - data.data))) / sq(MAX_RSSI - MIN_RSSI);
                if (data.data >= MAX_RSSI ) v = 99;
                if (data.data < MIN_RSSI) v = 0;

                listener.onRSSIData(v)
            }
            Protocol.CRSF_UP_LQ -> {
                listener.onUpLqData(data.data)
            }
            Protocol.CRSF_DN_LQ -> {
                listener.onDnLqData(data.data)
            }
            Protocol.ELRS_RF_MODE -> {
                listener.onElrsModeModeData(data.data)
            }
            Protocol.FUEL -> {
                listener.onFuelData(data.data)
            }
            Protocol.FLYMODE -> {
                data.rawData?.let {
                    val stringLength = it.indexOfFirst { it == 0x00.toByte() }
                    val flightMode = String(it, 1, stringLength-1 )
                    val report = parseFlightMode(flightMode)
                    if (report != null) {
                        listener.onFlyModeData(report.armed, false, report.mode, null)
                    } else {
                        Log.d("CrsfData", "Bad mode $flightMode")
                    }
                }
            }
            Protocol.PITCH -> {
                val pitch = Math.toDegrees(data.data.toDouble() / 10000)
                listener.onPitchData(pitch.toFloat())
            }
            Protocol.ROLL -> {
                val roll = Math.toDegrees(data.data.toDouble() / 10000)
                listener.onRollData(roll.toFloat())
            }
            Protocol.YAW -> {
                val yaw = Math.toDegrees(data.data.toDouble() / 10000)
                listener.onHeadingData(yaw.toFloat())
            }
            in Protocol.RC_CHANNEL_0..Protocol.RC_CHANNEL_15 -> {
                val index = data.telemetryType - Protocol.RC_CHANNEL_0;
                rcChannels[index] = data.data
                // a frame carries all 16 channels, one at a time: tell once it is complete
                if (data.telemetryType == Protocol.RC_CHANNEL_15) listener.onRCChannels(rcChannels)
            }
            Protocol.DN_SNR -> {
                listener.onDNSNRData(data.data)
            }
            Protocol.UP_SNR -> {
                listener.onUPSNRData(data.data)
            }
            Protocol.ANT -> {
                listener.onAntData(data.data)
            }
            Protocol.POWER -> {
                listener.onPowerData(data.data)
            }
            Protocol.RSSI_DBM_1 -> {
                listener.onRssiDbm1Data(data.data)
            }
            Protocol.RSSI_DBM_2 -> {
                listener.onRssiDbm2Data(data.data)
            }
            Protocol.RSSI_DBM_D -> {
                listener.onRssiDbmdData(data.data)
            }
            Protocol.VBAT_OR_CELL -> {
                val value = data.data / 10f
                listener.onVBATOrCellData(value)
            }
            Protocol.DISTANCE -> {
                listener.onDistanceData(data.data)
            }
            else -> {
                decoded = false
            }
        }

        if (newLatitude && newLongitude) {
            if (latitude != 0.0 && longitude != 0.0) {
                listener.onGPSData(latitude, longitude)
            }
            newLatitude = false
            newLongitude = false
        }

        if (decoded) {
            listener.onSuccessDecode()
        }
    }

    /** A flight mode as the flight controller reported it: whether it is armed, and the mode, if known. */
    class FlightModeReport(val armed: Boolean, val mode: DataDecoder.Companion.FlyMode?)

    companion object {
        private val DISARMED_STATES = mapOf(
            "WAIT" to DataDecoder.Companion.FlyMode.WAIT,
            "!ERR" to DataDecoder.Companion.FlyMode.ERROR,
            "OK" to DataDecoder.Companion.FlyMode.ACRO
        )

        private val MODES = mapOf(
            "AIR" to DataDecoder.Companion.FlyMode.ACRO,
            "ACRO" to DataDecoder.Companion.FlyMode.ACRO,
            "!FS!" to DataDecoder.Companion.FlyMode.FAILSAFE,
            "MANU" to DataDecoder.Companion.FlyMode.MANUAL,
            "PASS" to DataDecoder.Companion.FlyMode.MANUAL,
            "RTH" to DataDecoder.Companion.FlyMode.RTH,
            "HOLD" to DataDecoder.Companion.FlyMode.LOITER,
            "POSH" to DataDecoder.Companion.FlyMode.HOLD,
            "HRST" to DataDecoder.Companion.FlyMode.HOME_RESET,
            "3CRS" to DataDecoder.Companion.FlyMode.CRUISE3D,
            "CRUZ" to DataDecoder.Companion.FlyMode.CRUISE3D,
            "CRS" to DataDecoder.Companion.FlyMode.CRUISE,
            "CRSH" to DataDecoder.Companion.FlyMode.CRUISE,
            "AH" to DataDecoder.Companion.FlyMode.ALTHOLD,
            "ALTH" to DataDecoder.Companion.FlyMode.ALTHOLD,
            "WP" to DataDecoder.Companion.FlyMode.WAYPOINT,
            "ANGL" to DataDecoder.Companion.FlyMode.ANGLE,
            "STAB" to DataDecoder.Companion.FlyMode.ANGLE,
            "HOR" to DataDecoder.Companion.FlyMode.HORIZON
        )

        /**
         * The text of a CRSF flight mode frame.
         *
         * - INAV says "OK", "WAIT" or "!ERR" while disarmed, and the mode while armed.
         * - Betaflight (and ArduPilot) always say the mode, and add one character while
         *   disarmed: '*' ready to arm, '!' arming disabled, '?' GPS rescue not ready.
         * - "!FS!" alone is failsafe, armed or not: it is reported as armed, as before.
         *
         * A mode not known here is reported without a mode. Null: not a flight mode.
         */
        fun parseFlightMode(text: String): FlightModeReport? {
            if (text.isEmpty()) return null
            DISARMED_STATES[text]?.let { return FlightModeReport(false, it) }
            if (text == "!FS!") return FlightModeReport(true, DataDecoder.Companion.FlyMode.FAILSAFE)
            val disarmed = text.last() in "*!?"
            val name = if (disarmed) text.dropLast(1) else text
            if (name.isEmpty() || name.any { it < ' ' || it > '~' }) return null
            return FlightModeReport(!disarmed, MODES[name])
        }
    }
}
