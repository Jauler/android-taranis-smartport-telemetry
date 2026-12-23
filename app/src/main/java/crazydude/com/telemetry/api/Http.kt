package crazydude.com.telemetry.api

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** One HTTP request at a time, whatever carries it (tests answer it themselves). */
interface Http {
    class Response(val code: Int, val body: ByteArray)

    /**
     * [body]: POST, else GET. An error status is a [Response] too.
     *
     * @throws IOException no answer: no network, a timeout
     */
    fun request(url: String, headers: Map<String, String>, body: ByteArray? = null): Response
}

class UrlConnectionHttp : Http {

    override fun request(url: String, headers: Map<String, String>, body: ByteArray?): Http.Response {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            val stream: InputStream? = if (code >= 400) connection.errorStream else connection.inputStream
            return Http.Response(code, stream?.use { readAll(it) } ?: ByteArray(0))
        } finally {
            connection.disconnect()
        }
    }

    private fun readAll(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        input.copyTo(out)
        return out.toByteArray()
    }

    companion object {
        private const val TIMEOUT_MS = 10_000
    }
}

/** The server answered, but with an error. */
class HttpStatusException(val code: Int, what: String) : IOException("$what: HTTP $code")

/** The login was refused: trying again with the same account is of no use. */
class LoginRejectedException(val reason: String) : IOException("Login rejected: $reason")
