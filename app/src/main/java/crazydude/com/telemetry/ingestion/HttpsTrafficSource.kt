package crazydude.com.telemetry.ingestion

import crazydude.com.telemetry.api.FirebaseAuth
import crazydude.com.telemetry.api.HttpsTrafficAccount
import crazydude.com.telemetry.api.HttpsTrafficClient
import crazydude.com.telemetry.api.UrlConnectionHttp
import crazydude.com.telemetry.operation.Aircraft
import crazydude.com.telemetry.operation.TrafficSource
import kotlin.math.roundToInt

/** The HTTPS traffic source: its client, and its aircraft as the flight operation knows them. */
object HttpsTrafficSource {

    /** Debug builds only: a mock login server instead of Google's, e.g. http://127.0.0.1:8080. */
    @Volatile
    var debugAuthUrl: String? = null

    fun client(account: HttpsTrafficAccount, store: FirebaseAuth.TokenStore): HttpsTrafficClient {
        val http = UrlConnectionHttp()
        val mock = debugAuthUrl
        val auth = if (mock == null) FirebaseAuth(account, http, store)
        else FirebaseAuth(account, http, store, identityUrl = mock, secureTokenUrl = mock)
        return HttpsTrafficClient(account, auth, http)
    }

    /** Those in the air and not known to be above [ceilingM]. */
    fun toAircraft(traffic: List<HttpsTrafficClient.Traffic>, ceilingM: Int): List<Aircraft> = traffic
        .filter { !it.grounded && (it.altitude ?: 0.0) <= ceilingM }
        .map { toAircraft(it) }
        .sortedByDescending { it.fixTimeS }
        .distinctBy { it.id }

    private fun toAircraft(t: HttpsTrafficClient.Traffic) = Aircraft(
        id = "https:" + (t.id ?: t.callSign ?: "${t.lat},${t.lon}"),
        lat = t.lat.toFloat(),
        lon = t.lon.toFloat(),
        altMeters = t.altitude?.roundToInt(),
        speedKmh = t.groundSpeed?.let { (it * 3.6).roundToInt() },
        track = t.course?.roundToInt(),
        callsign = t.callSign ?: "",
        flightNumber = "",
        registration = "",
        aircraftType = t.aircraftType ?: "",
        route = "",
        onGround = false,
        vspeedMs = (t.verticalRate ?: 0.0).toFloat(),
        sources = setOf(TrafficSource.HTTPS),
        fixTimeS = t.lastUpdate,
        accuracyM = t.accuracy?.toFloat()
    )
}
