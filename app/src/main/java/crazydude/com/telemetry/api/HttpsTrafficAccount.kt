package crazydude.com.telemetry.api

import crazydude.com.telemetry.BuildConfig
import java.net.MalformedURLException
import java.net.URL

/** What the HTTPS traffic source needs to know, all of it from the settings; nothing has a default. */
data class HttpsTrafficAccount(
    val username: String = "",
    val password: String = "",
    /** The address of the aircraft request, path included. */
    val url: String = "",
    val apiKey: String = "",
    val userAgent: String = ""
) {

    /** What keeps the source from starting, in words; null: nothing. */
    fun problem(): String? {
        val missing = listOf(
            "username" to username, "password" to password, "URL" to url,
            "API key" to apiKey, "user-agent" to userAgent
        ).filter { it.second.isBlank() }.map { it.first }
        if (missing.isNotEmpty()) return missing.joinToString(", ") + " missing"
        if (!secure(url)) return "URL must be a https:// address"
        if (userAgent.any { it < ' ' || it > '~' }) return "user-agent has characters which cannot be sent"
        return null
    }

    /** Never prints the password or the key. */
    override fun toString() = "HttpsTrafficAccount(${problem() ?: "complete"})"

    private fun secure(address: String): Boolean =
        try {
            val url = URL(address)
            // debug builds: a mock server on the phone itself
            url.host.isNotEmpty() && (url.protocol == "https" || (BuildConfig.DEBUG && url.host == "127.0.0.1"))
        } catch (e: MalformedURLException) {
            false
        }
}
