package crazydude.com.telemetry.api

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/**
 * A Firebase email and password login (Identity Platform REST): keeps the ID token, refreshes it
 * before it expires, and logs in again when the refresh is refused. The last tokens are kept in
 * [store], so that a restart of the app needs no new login.
 *
 * Not thread safe: used from the thread that fetches. Nothing here logs: the tokens and the uid
 * are credentials.
 */
class FirebaseAuth(
    private val account: HttpsTrafficAccount,
    private val http: Http,
    private val store: TokenStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val identityUrl: String = IDENTITY_URL,
    private val secureTokenUrl: String = SECURE_TOKEN_URL
) {

    class Tokens(val idToken: String, val refreshToken: String, val uid: String, val expiresAtMs: Long)

    /** Where the last tokens of the account are kept. */
    interface TokenStore {
        /** null: none kept for this account. */
        fun load(account: HttpsTrafficAccount): Tokens?
        /** null: forget them. */
        fun save(account: HttpsTrafficAccount, tokens: Tokens?)
    }

    /** Keeps nothing: every new [FirebaseAuth] logs in with the password. */
    object NoStore : TokenStore {
        override fun load(account: HttpsTrafficAccount): Tokens? = null
        override fun save(account: HttpsTrafficAccount, tokens: Tokens?) {}
    }

    private var tokens: Tokens? = null
    private var loaded = false

    /** Tokens valid for a while yet: kept, refreshed or from a new login, in this order. */
    fun tokens(): Tokens {
        if (!loaded) {
            tokens = store.load(account)
            loaded = true
        }
        val current = tokens ?: return signIn()
        return if (clock() >= current.expiresAtMs - REFRESH_MARGIN_MS) renew() else current
    }

    /** New tokens, though the present ones have not expired (the server refused them). */
    fun renew(): Tokens {
        val current = tokens ?: return signIn()
        val body = "grant_type=refresh_token&refresh_token=" + encode(current.refreshToken)
        val response = post("$secureTokenUrl/token", "application/x-www-form-urlencoded", body)
        if (response.code != 200) {
            if (!refused(response.code)) throw HttpStatusException(response.code, "Token refresh")
            keep(null)
            return signIn()
        }
        return keep(parse(response) {
            Tokens(it.getString("id_token"), it.getString("refresh_token"), it.optString("user_id", current.uid), expiry(it, "expires_in"))
        })!!
    }

    private fun signIn(): Tokens {
        val body = JSONObject()
            .put("email", account.username)
            .put("password", account.password)
            .put("returnSecureToken", true)
            .toString()
        val response = post("$identityUrl/accounts:signInWithPassword", "application/json", body)
        if (response.code != 200) {
            val reason = errorMessage(response)
            // "too many attempts" comes as a 400 too, but passes
            if (refused(response.code) && !reason.startsWith("TOO_MANY_ATTEMPTS")) throw LoginRejectedException(reason)
            throw HttpStatusException(response.code, "Login")
        }
        return keep(parse(response) {
            Tokens(it.getString("idToken"), it.getString("refreshToken"), it.getString("localId"), expiry(it, "expiresIn"))
        })!!
    }

    private fun keep(tokens: Tokens?): Tokens? {
        this.tokens = tokens
        store.save(account, tokens)
        return tokens
    }

    private fun post(url: String, contentType: String, body: String): Http.Response = http.request(
        "$url?key=${encode(account.apiKey)}",
        mapOf("Content-Type" to contentType, "User-Agent" to account.userAgent),
        body.toByteArray()
    )

    private fun parse(response: Http.Response, block: (JSONObject) -> Tokens): Tokens =
        try {
            block(JSONObject(response.body.toString(Charsets.UTF_8)))
        } catch (e: JSONException) {
            // the exception may quote the answer, tokens included: not passed on
            throw IOException("Unexpected answer to the login")
        }

    private fun expiry(json: JSONObject, name: String): Long = clock() + json.optLong(name, 3600) * 1000

    private fun errorMessage(response: Http.Response): String =
        try {
            JSONObject(response.body.toString(Charsets.UTF_8)).getJSONObject("error").getString("message")
        } catch (e: JSONException) {
            "HTTP ${response.code}"
        }

    private fun refused(code: Int) = code == 400 || code == 401 || code == 403

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    companion object {
        const val IDENTITY_URL = "https://identitytoolkit.googleapis.com/v1"
        const val SECURE_TOKEN_URL = "https://securetoken.googleapis.com/v1"
        const val REFRESH_MARGIN_MS = 300_000L
    }
}
