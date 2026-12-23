package crazydude.com.telemetry.manager

import android.content.Context
import crazydude.com.telemetry.R
import crazydude.com.telemetry.maps.osm.OsmMapWrapper
import crazydude.com.telemetry.vectoring.VectoringConfig
import crazydude.com.telemetry.vectoring.VectoringSettings
import org.json.JSONArray
import org.json.JSONObject

class PreferenceManager(context: Context) {

    private val sharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val defaultHeadlineColor = context.resources.getColor(R.color.colorHeadline)
    private val defaultPlaneColor = context.resources.getColor(R.color.colorPlane)
    private val defaultRouteColor = context.resources.getColor(R.color.colorRoute)
    private val defaultFlightPlanColor = context.resources.getColor(R.color.colorFlightPlan)
    private val defaultHomeLineColor = context.resources.getColor(R.color.colorHomeLine)

    companion object {
        const val SENSOR_HEIGHT_ABOVE_GROUND = "Height above ground"
        const val SENSOR_ALTITUDE_LIMIT = "Altitude limit"
        const val SENSOR_GROUND_ELEVATION = "Ground elevation"
        const val SENSOR_SURFACE_ELEVATION = "Elevation with trees and buildings"
        const val SENSOR_MIN_LOS_ALTITUDE = "Min line of sight altitude"

        val sensors = setOf(
            SensorSetting("Satellites", 1),
            SensorSetting("Battery", 2),
            SensorSetting("Voltage", 3),
            SensorSetting("Amperage", 4),
            SensorSetting("Speed", 0, "bottom"),
            SensorSetting("Distance", 1, "bottom"),
            SensorSetting("TraveledDistance", 2, "bottom"),
            SensorSetting("Altitude", 3, "bottom"),
            SensorSetting("Phone Battery", 5),
            SensorSetting("RC Channels", 4, "bottom", false),
            SensorSetting("Rssi", 0 ),
            SensorSetting("Uplink SNR", 6, "top", false ),
            SensorSetting("Downlink SNR", 7, "top", false ),
            SensorSetting("Uplink LQ", 8, "top", false ),
            SensorSetting("Downlink LQ", 9, "top", false ),
            SensorSetting("ELRS Rate", 10, "top", false ),
            SensorSetting("Active Antena", 11, "top", false ),
            SensorSetting("Uplink Power", 12, "top", false ),
            SensorSetting("Uplink Antena 1 RSSI, dbm", 13, "top", false ),
            SensorSetting("Uplink Antena 2 RSSI, dbm", 14, "top", false ),
            SensorSetting("Downlink Antena RSSI, dbm", 15, "top", false ),
            SensorSetting("AirSpeed", 5, "bottom", false),
            SensorSetting("Vertical Speed", 6, "bottom", false),
            SensorSetting("Cell Voltage", 16, "top", false ),
            SensorSetting("Altitude above MSL", 7, "bottom", false),
            SensorSetting("Throttle", 8, "bottom", false),
            SensorSetting("Telemetry rate", 17, "top", false ),
            SensorSetting(SENSOR_HEIGHT_ABOVE_GROUND, 9, "bottom"),
            SensorSetting(SENSOR_ALTITUDE_LIMIT, 10, "bottom"),
            SensorSetting(SENSOR_GROUND_ELEVATION, 11, "bottom"),
            SensorSetting(SENSOR_MIN_LOS_ALTITUDE, 13, "bottom"),
            SensorSetting(SENSOR_SURFACE_ELEVATION, 12, "bottom")
        )

        /** Sensors which only work with terrain data; hidden when there is none. */
        val terrainSensors = setOf(
            SENSOR_HEIGHT_ABOVE_GROUND, SENSOR_ALTITUDE_LIMIT, SENSOR_GROUND_ELEVATION, SENSOR_MIN_LOS_ALTITUDE,
            SENSOR_SURFACE_ELEVATION
        )
    }

    fun registerListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        sharedPreferences.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        sharedPreferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun isLoggingEnabled(): Boolean {
        return sharedPreferences.getBoolean("logging_enabled", true)
    }

    /** RC channels frames kept in the raw log per second; 0: all of them. */
    fun getLogRcChannelsRate(): Int {
        return sharedPreferences.getString("log_rc_channels_rate", "5")?.toIntOrNull() ?: 5
    }

    fun isCSVLoggingEnabled(): Boolean {
        return sharedPreferences.getBoolean("csv_logging_enabled", true)
    }

    fun isLoggingSet(): Boolean {
        return sharedPreferences.contains("logging_enabled")
    }

    fun setLoggingEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("logging_enabled", enabled)
            .apply()
    }

    fun isHeadingLineEnabled(): Boolean {
        return sharedPreferences.getBoolean("show_heading_line", true)
    }

    fun getHeadLineColor(): Int {
        return sharedPreferences.getInt("headline_color", defaultHeadlineColor)
    }

    fun getPlaneColor(): Int {
        return sharedPreferences.getInt("drone_color", defaultPlaneColor)
    }

    fun getBatteryUnits(): String {
        return sharedPreferences.getString("battery_units", "mAh") ?: "mAh"
    }

    fun getReportVoltage(): String {
        return sharedPreferences.getString("report_voltage", "Battery") ?: "Battery"
    }

    fun showArtificialHorizonView(): Boolean {
        return sharedPreferences.getBoolean("show_artificial_horizon", true)
    }

    fun getMapType(): Int {
        return sharedPreferences.getInt("map_type", OsmMapWrapper.MAP_TYPE_DEFAULT)
    }

    fun setMapType(mapType: Int) {
        sharedPreferences.edit().putInt("map_type", mapType).apply()
    }

    fun getRouteColor(): Int {
        return sharedPreferences.getInt("route_color", defaultRouteColor)
    }

    fun getSensorsSettings(): List<SensorSetting> {
        val settings = sensors.map {
            SensorSetting(
                it.name,
                sharedPreferences.getInt(it.name + "_index", it.index),
                sharedPreferences.getString(it.name + "_position", it.position),
                sharedPreferences.getBoolean(it.name + "_shown", it.shown)
            )
        }
        // Once the user has saved an order, the default index of a sensor added later can be
        // the saved index of another one: put such new sensors after the saved ones instead.
        val (added, saved) = settings.partition { !sharedPreferences.contains(it.name + "_index") }
        if (added.isEmpty() || saved.isEmpty()) return settings
        val next = HashMap<String, Int>()
        saved.forEach {
            next[it.position] = Math.max(next[it.position] ?: 0, it.index + 1)
        }
        val moved = added.sortedBy { it.index }.associate { setting ->
            val index = next[setting.position] ?: 0
            next[setting.position] = index + 1
            setting.name to setting.copy(index = index)
        }
        return settings.map { moved[it.name] ?: it }
    }

    fun setSensorsSettings(data: List<SensorSetting>) {
        val commit = sharedPreferences.edit()
        data.forEach {
            commit.putInt(it.name + "_index", it.index)
            commit.putString(it.name + "_position", it.position)
            commit.putBoolean(it.name + "_shown", it.shown)
        }
        commit.apply()
    }

    fun getUsbSerialBaudrate() : Int {
       return sharedPreferences.getString("usb_serial_baudrate", "57600")?.toInt() ?: 57600
    }

	data class SensorSetting(
        val name: String,
        val index: Int,
        val position: String = "top",
        val shown: Boolean = true
    )

    fun isFullscreenWindow(): Boolean {
        return sharedPreferences.getBoolean("fullscreen_window", false)
    }

    fun setFullscreenWindow( state: Boolean ) {
        sharedPreferences.edit().putBoolean("fullscreen_window", state).apply()
    }

    fun getScreenOrientationLock() : String {
        return sharedPreferences.getString("screen_orientation_lock", "No lock") ?: "No lock"
    }

    fun getReconnectionEnabled(): Boolean {
        return sharedPreferences.getBoolean("connection_reconnect", true)
    }

    fun getConnectionVoiceMessagesEnabled(): Boolean {
        return sharedPreferences.getBoolean("connection_voice_messages", true)
    }

    fun getMaxRoutePoints() : Int {
        return sharedPreferences.getString("route_max_points", "-1")?.toInt() ?: -1
    }

    fun getPlaybackAutostart() : Boolean {
        return sharedPreferences.getBoolean("playback_autostart", true)
    }

    /** Size of the text and icons of the sensor bars, as a fraction of the normal size. */
    fun getSensorScale(): Float {
        val percent = sharedPreferences.getString("sensor_scale", "100")?.toFloatOrNull() ?: 100f
        return Math.max(40f, Math.min(150f, percent)) / 100f
    }

    fun getPlaybackDuration() : Int {
        return sharedPreferences.getString("playback_duration", "30")?.toInt() ?: 30
    }

    fun setPlaybackDuration( v : Int)  {
        sharedPreferences.edit().putString("playback_duration", v.toString()).apply();
    }

    fun getLastSelectedDataPooler() : String {
        return sharedPreferences.getString("last_data_pooler", "") ?: ""
    }

    fun setLastSelectedDataPooler(pooler: String) {
        sharedPreferences.edit().putString("last_data_pooler", pooler).apply()
    }

    fun getLastSelectedBluetoothDeviceAddress() : String {
        return sharedPreferences.getString("last_bt_address", "") ?: ""
    }

    fun setLastSelectedBluetoothDeviceAddress(pooler: String) {
        sharedPreferences.edit().putString("last_bt_address", pooler).apply()
    }

    fun getLastSelectedBLEDeviceAddress() : String {
        return sharedPreferences.getString("last_ble_address", "") ?: ""
    }

    fun setLastSelectedBLEDeviceAddress(pooler: String) {
        sharedPreferences.edit().putString("last_ble_address", pooler).apply()
    }

    fun isFlightPlansEnabled(): Boolean {
        return sharedPreferences.getBoolean("show_flight_plans", true)
    }

    fun getFlightPlanColor(): Int {
        return sharedPreferences.getInt("flight_plan_color", defaultFlightPlanColor)
    }

    fun isHomeLineEnabled(): Boolean {
        return sharedPreferences.getBoolean("show_home_line", true)
    }

    fun getHomeLineColor(): Int {
        return sharedPreferences.getInt("home_line_color", defaultHomeLineColor)
    }

    fun isUtmZonesEnabled(): Boolean {
        return sharedPreferences.getBoolean("utm_zones_enabled", true)
    }

    fun isUtmZonesTtsEnabled(): Boolean {
        return sharedPreferences.getBoolean("utm_zones_tts", true)
    }

    /** ATZs are shown only with the drone zones. */
    fun isAtzEnabled(): Boolean {
        return isUtmZonesEnabled() && sharedPreferences.getBoolean("utm_atz_enabled", true)
    }

    fun getAtzDistanceKm(): Int {
        return sharedPreferences.getString("utm_atz_distance_km", "10")?.toIntOrNull() ?: 10
    }

    fun isFr24Enabled(): Boolean {
        return sharedPreferences.getBoolean("fr24_enabled", false)
    }

    fun isHttpsTrafficEnabled(): Boolean {
        return sharedPreferences.getBoolean("https_traffic_enabled", false)
    }

    // the settings below apply to both traffic sources; their keys are older than the second one

    fun getFr24RadiusKm(): Int {
        return sharedPreferences.getString("fr24_radius_km", "50")?.toIntOrNull() ?: 50
    }

    fun getFr24DisplayAltCeilingM(): Int {
        return sharedPreferences.getString("fr24_display_alt_ceiling", "3000")?.toIntOrNull() ?: 3000
    }

    fun getFr24WarningAltCeilingM(): Int {
        return sharedPreferences.getString("fr24_warning_alt_ceiling", "1500")?.toIntOrNull() ?: 1500
    }

    fun getFr24WarningDistanceM(): Int {
        return sharedPreferences.getString("fr24_warning_distance", "5000")?.toIntOrNull() ?: 5000
    }

    fun getFr24PollIntervalSec(): Int {
        return sharedPreferences.getString("fr24_poll_interval", "10")?.toIntOrNull() ?: 10
    }

    fun isFlightPlanNamesEnabled(): Boolean {
        return sharedPreferences.getBoolean("show_flight_plan_names", true)
    }

    // --- Terrain ---

    private fun getFloat(key: String, default: Float): Float {
        return sharedPreferences.getString(key, null)?.replace(',', '.')?.toFloatOrNull() ?: default
    }

    /**
     * "takeoff": the altitude sensor is relative to the takeoff point; "msl": above sea level.
     * Anything else (e.g. the former "auto") counts as "takeoff".
     */
    fun getTerrainAltitudeReference(): String {
        return sharedPreferences.getString("terrain_alt_reference", "takeoff") ?: "takeoff"
    }

    /** Maximum allowed height above ground, meters. */
    fun getTerrainHeightLimit(): Float {
        return getFloat("terrain_height_limit", 120f)
    }

    /** Height above ground of the antenna the aircraft talks to. */
    fun getTerrainAntennaHeight(): Float {
        return getFloat("terrain_antenna_height", 2f)
    }

    fun getTerrainLosIgnoreNear(): Float {
        return getFloat("terrain_los_ignore_near", 50f)
    }

    fun getTerrainLosMargin(): Float {
        return getFloat("terrain_los_margin", 0f)
    }

    /** Frequency of the radio link the line of sight is calculated for, MHz; 0: bare straight line. */
    fun getTerrainLosFrequency(): Float {
        return getFloat("terrain_los_frequency", 5800f)
    }

    /** The line of sight readout does not turn red closer than this to the home point, meters. */
    fun getTerrainLosWarnMinDistance(): Float {
        return getFloat("terrain_los_warn_min_distance", 200f)
    }

    // --- Vectoring ---

    fun isVectoringEnabled(): Boolean {
        return sharedPreferences.getBoolean("vectoring_enabled", false)
    }

    fun isVectoringTtsEnabled(): Boolean {
        return sharedPreferences.getBoolean("vectoring_tts", true)
    }

    /** The plan vectoring guides along; null: none chosen. */
    fun getVectoringPlanId(): String? {
        return sharedPreferences.getString("vectoring_plan_id", null)
    }

    fun setVectoringPlanId(id: String?) {
        sharedPreferences.edit().putString("vectoring_plan_id", id).apply()
    }

    fun getVectoringConfig(): VectoringConfig {
        val d = VectoringSettings()
        return VectoringConfig(
            isVectoringEnabled(),
            getVectoringPlanId(),
            VectoringSettings(
                pushM = getFloat("vectoring_push_m", d.pushM.toFloat()).toDouble(),
                reversalM = getFloat("vectoring_reversal_m", d.reversalM.toFloat()).toDouble(),
                reversalMs = (getFloat("vectoring_reversal_s", d.reversalMs / 1000f) * 1000).toLong(),
                windowM = getFloat("vectoring_window_m", d.windowM.toFloat()).toDouble(),
                jumpMarginM = getFloat("vectoring_jump_margin_m", d.jumpMarginM.toFloat()).toDouble(),
                reassuranceMs = (getFloat("vectoring_reassurance_s", d.reassuranceMs / 1000f) * 1000).toLong(),
                noPositionMs = (getFloat("vectoring_no_position_s", d.noPositionMs / 1000f) * 1000).toLong()
            )
        )
    }

    // --- ELRS sniffer binding phrases ---

    data class BindingPhrase(val name: String, val phrase: String)

    fun getBindingPhrases(): List<BindingPhrase> {
        val json = sharedPreferences.getString("elrs_binding_phrases", null) ?: return emptyList()
        return try {
            val array = JSONArray(json)
            (0 until array.length()).map {
                val item = array.getJSONObject(it)
                BindingPhrase(item.getString("name"), item.getString("phrase"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun setBindingPhrases(phrases: List<BindingPhrase>) {
        val array = JSONArray()
        phrases.forEach { array.put(JSONObject().put("name", it.name).put("phrase", it.phrase)) }
        sharedPreferences.edit().putString("elrs_binding_phrases", array.toString()).apply()
    }

    /** The UID the sniffer receiver reported last, "1,2,3,4,5,6"; null if never applied. */
    fun getAppliedBindingUid(): String? {
        return sharedPreferences.getString("elrs_binding_applied_uid", null)
    }

    fun setAppliedBindingUid(uid: String) {
        sharedPreferences.edit().putString("elrs_binding_applied_uid", uid).apply()
    }
}
