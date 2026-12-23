package crazydude.com.telemetry.api

import crazydude.com.telemetry.maps.Position
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder

/** The aircraft of a provider with a Firebase login: `GET {URL}?viewport=S,W,N,E&...`. */
class HttpsTrafficClient(
    private val account: HttpsTrafficAccount,
    private val auth: FirebaseAuth,
    private val http: Http
) {

    /** An aircraft as the provider reports it. Units: metres, metres per second, degrees, Unix seconds. */
    data class Traffic(
        val id: String?,
        val aircraftType: String?,
        val lastUpdate: Long,
        val lat: Double,
        val lon: Double,
        val altitude: Double?,
        val verticalRate: Double?,
        val accuracy: Double?,
        val course: Double?,
        val groundSpeed: Double?,
        val status: String?,
        val callSign: String?
    ) {
        val grounded: Boolean get() = status == "GROUNDED"
    }

    /**
     * The aircraft within [radiusM] of [center], those on the ground included.
     *
     * @throws LoginRejectedException the login was refused
     * @throws HttpStatusException the server answered with an error
     * @throws IOException no answer, or not one we understand
     */
    fun fetch(center: Position, radiusM: Double): List<Traffic> {
        val tokens = auth.tokens()
        var response = get(tokens, center, radiusM)
        if (response.code == 401 || response.code == 403) {
            // the token went stale or was revoked: once more with a new one
            response = get(auth.renew(), center, radiusM)
        }
        if (response.code != 200) throw HttpStatusException(response.code, "Traffic")
        return parse(response.body.toString(Charsets.UTF_8))
    }

    private fun get(tokens: FirebaseAuth.Tokens, center: Position, radiusM: Double): Http.Response {
        return http.request(
            account.url + (if ('?' in account.url) "&" else "?") + query(center, radiusM, tokens.uid),
            mapOf(
                "Content-Type" to "application/json",
                "Cache-Control" to "no-cache, no-store, must-revalidate",
                "Pragma" to "no-cache",
                "Authorization" to "Bearer ${tokens.idToken}",
                "User-Agent" to account.userAgent
            )
        )
    }

    companion object {
        private const val METERS_PER_DEGREE = 111_320.0
        /** Columns of an aircraft given as an array. The call sign is the last of them we need. */
        private const val MIN_COLUMNS = 16
        /** -31999 ft: altitude not known. */
        private const val UNKNOWN_ALTITUDE_FT = -31999.0

        fun query(center: Position, radiusM: Double, uid: String): String {
            val dLat = radiusM / METERS_PER_DEGREE
            val dLon = dLat / Math.max(Math.cos(Math.toRadians(center.lat)), 0.01)
            val viewport = listOf(
                Math.max(center.lat - dLat, -90.0), Math.max(center.lon - dLon, -180.0),
                Math.min(center.lat + dLat, 90.0), Math.min(center.lon + dLon, 180.0)
            ).joinToString(",") { BigDecimal(it).setScale(5, RoundingMode.HALF_UP).toPlainString() }
            // no altitude limit: the server might leave out aircraft at an unknown altitude
            return "viewport=$viewport&show_grounded=true&uid=" + URLEncoder.encode(uid, "UTF-8").replace("+", "%20")
        }

        /**
         * The answer is a list of aircraft, arrays or objects, maybe after an id of the batch, or
         * an object with such a list as "traffic".
         *
         * @throws IOException it is something else: not to be taken for an empty sky
         */
        fun parse(text: String): List<Traffic> {
            val root = try {
                JSONTokener(text).nextValue()
            } catch (e: JSONException) {
                throw IOException("Traffic: the answer is not JSON")
            }
            val list = when (root) {
                is JSONArray -> root
                is JSONObject -> root.optJSONArray("traffic") ?: JSONArray().put(root)
                else -> throw IOException("Traffic: the answer is not JSON")
            }
            val items = (0 until list.length()).map { list.opt(it) }.filterIndexed { i, item ->
                i > 0 || item is JSONArray || item is JSONObject
            }
            val aircraft = items.mapNotNull {
                when (it) {
                    is JSONArray -> fromRow(it)
                    is JSONObject -> fromObject(it)
                    else -> null
                }
            }
            if (aircraft.isEmpty() && items.isNotEmpty()) throw IOException("Traffic: no aircraft in the answer can be read")
            return aircraft
        }

        private fun fromRow(row: JSONArray): Traffic? {
            if (row.length() < MIN_COLUMNS) return null
            return traffic(
                row.opt(0), row.opt(3), row.opt(4), row.opt(5), row.opt(6), row.opt(7), row.opt(8),
                row.opt(9), row.opt(11), row.opt(12), row.opt(13), row.opt(15)
            )
        }

        private fun fromObject(o: JSONObject): Traffic? = traffic(
            o.opt("id"), o.opt("aircraftType"), o.opt("lastUpdate"), o.opt("latitude"), o.opt("longitude"),
            o.opt("altitude"), o.opt("verticalRate"), o.opt("accuracy"), o.opt("course"), o.opt("groundSpeed"),
            o.opt("status"), o.opt("callSign")
        )

        /** null without a position or its time. */
        private fun traffic(
            id: Any?, type: Any?, lastUpdate: Any?, lat: Any?, lon: Any?, altitude: Any?, verticalRate: Any?,
            accuracy: Any?, course: Any?, groundSpeed: Any?, status: Any?, callSign: Any?
        ): Traffic? {
            return Traffic(
                string(id), string(type), number(lastUpdate)?.toLong() ?: return null,
                number(lat) ?: return null, number(lon) ?: return null,
                number(altitude)?.takeIf { Math.abs(it / 0.3048 - UNKNOWN_ALTITUDE_FT) > 2 },
                number(verticalRate), number(accuracy), number(course), number(groundSpeed),
                string(status)?.toUpperCase(), string(callSign)
            )
        }

        private fun string(value: Any?): String? =
            if (value == null || value === JSONObject.NULL) null else value.toString().trim().ifEmpty { null }

        private fun number(value: Any?): Double? {
            val number = when (value) {
                is Number -> value.toDouble()
                is String -> value.toDoubleOrNull()
                else -> null
            }
            return number?.takeIf { !it.isNaN() && !it.isInfinite() }
        }
    }
}
