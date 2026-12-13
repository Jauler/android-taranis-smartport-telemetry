package crazydude.com.telemetry.api

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the UAS geographical zones from the Lithuanian UTM (utm.ans.lt): the GeoJSON its
 * public map loads. Not a documented API.
 */
open class UtmClient(private val url: String = ENDPOINT) {

    sealed class Result {
        /** The zones changed (or nothing was stored yet): the new document and its ETag. */
        class Data(val json: String, val etag: String?) : Result()
        /** Same as the stored copy. */
        object NotModified : Result()
    }

    /** Throws [IOException] on any failure: no network, a timeout, an HTTP error. */
    open fun fetch(etag: String?): Result {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            // Cloudflare in front of the site answers other user agents with a challenge page
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "application/json")
            if (etag != null) connection.setRequestProperty("If-None-Match", etag)
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) return Result.NotModified
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            val json = connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            return Result.Data(json, connection.getHeaderField("ETag"))
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val ENDPOINT = "https://utm.ans.lt/avm/utm/uas.geojson"
        private const val TIMEOUT_MS = 20_000
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"
    }
}
