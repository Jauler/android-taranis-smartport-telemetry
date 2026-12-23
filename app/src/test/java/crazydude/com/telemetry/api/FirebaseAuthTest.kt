package crazydude.com.telemetry.api

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class FirebaseAuthTest {

    private var now = 1_000_000L
    private val store = MemoryTokenStore()

    private fun auth(http: Http, account: HttpsTrafficAccount = FakeHttp.account) = FirebaseAuth(account, http, store, { now })

    private inline fun <reified T : Exception> failsWith(block: () -> Unit): T {
        try {
            block()
        } catch (e: Exception) {
            return e as? T ?: throw e
        }
        fail("no exception")
        throw AssertionError()
    }

    @Test
    fun logsInWithThePasswordAndKeepsTheTokens() {
        val http = FakeHttp(FakeHttp.login(1))
        val auth = auth(http)
        assertEquals("id1", auth.tokens().idToken)
        assertEquals("id1", auth.tokens().idToken)  // no second request
        assertEquals(1, http.requests.size)
        val request = http.requests[0]
        assertEquals("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=KEY1", request.url)
        assertEquals("test-agent", request.headers["User-Agent"])
        val body = JSONObject(request.body)
        assertEquals("pilot@example.com", body.getString("email"))
        assertEquals("pass word", body.getString("password"))
        assertTrue(body.getBoolean("returnSecureToken"))
        assertEquals("refresh1", store.tokens!!.refreshToken)
        assertEquals(now + 3_600_000, store.tokens!!.expiresAtMs)
    }

    @Test
    fun refreshesFiveMinutesBeforeTheEnd() {
        val http = FakeHttp(FakeHttp.login(1), FakeHttp.refreshed(2))
        val auth = auth(http)
        auth.tokens()
        now += 3_300_000 - 1
        assertEquals("id1", auth.tokens().idToken)
        now += 1
        assertEquals("id2", auth.tokens().idToken)
        assertEquals("https://securetoken.googleapis.com/v1/token?key=KEY1", http.requests[1].url)
        assertEquals("grant_type=refresh_token&refresh_token=refresh1", http.requests[1].body)
        assertEquals("application/x-www-form-urlencoded", http.requests[1].headers["Content-Type"])
        assertEquals("refresh2", store.tokens!!.refreshToken)
    }

    @Test
    fun aRestartUsesTheTokensKept() {
        auth(FakeHttp(FakeHttp.login(1))).tokens()
        val none = FakeHttp()
        assertEquals("id1", auth(none).tokens().idToken)
        assertTrue(none.requests.isEmpty())
    }

    @Test
    fun aRestartAfterTheyExpiredRefreshesThem() {
        auth(FakeHttp(FakeHttp.login(1))).tokens()
        now += 24 * 3_600_000
        val http = FakeHttp(FakeHttp.refreshed(2))
        assertEquals("id2", auth(http).tokens().idToken)
        assertEquals(1, http.requests.size)
    }

    @Test
    fun aRefusedRefreshLogsInWithThePassword() {
        auth(FakeHttp(FakeHttp.login(1))).tokens()
        now += 24 * 3_600_000
        val http = FakeHttp(FakeHttp.error(400, "TOKEN_EXPIRED"), FakeHttp.login(3))
        assertEquals("id3", auth(http).tokens().idToken)
        assertEquals("refresh3", store.tokens!!.refreshToken)
    }

    @Test
    fun aRefreshWithoutNetworkOrWithAServerErrorKeepsTheTokens() {
        auth(FakeHttp(FakeHttp.login(1))).tokens()
        now += 24 * 3_600_000
        val auth = auth(FakeHttp(IOException("offline"), Http.Response(503, ByteArray(0)), FakeHttp.refreshed(2)))
        failsWith<IOException> { auth.tokens() }
        assertEquals(503, failsWith<HttpStatusException> { auth.tokens() }.code)
        assertEquals("refresh1", store.tokens!!.refreshToken)
        assertEquals("id2", auth.tokens().idToken)
    }

    @Test
    fun tokensOfAnotherAccountAreNotUsed() {
        auth(FakeHttp(FakeHttp.login(1))).tokens()
        val http = FakeHttp(FakeHttp.login(2))
        assertEquals("id2", auth(http, FakeHttp.account.copy(password = "other")).tokens().idToken)
    }

    @Test
    fun aRefusedLoginSaysWhy() {
        val e = failsWith<LoginRejectedException> { auth(FakeHttp(FakeHttp.error(400, "INVALID_LOGIN_CREDENTIALS"))).tokens() }
        assertEquals("INVALID_LOGIN_CREDENTIALS", e.reason)
        assertNull(store.tokens)
    }

    @Test
    fun tooManyAttemptsOrAServerErrorIsNotARefusal() {
        val auth = auth(FakeHttp(FakeHttp.error(400, "TOO_MANY_ATTEMPTS_TRY_LATER : wait"), Http.Response(500, ByteArray(0))))
        failsWith<HttpStatusException> { auth.tokens() }
        failsWith<HttpStatusException> { auth.tokens() }
    }

    @Test
    fun anAnswerWithoutTokensFailsWithoutQuotingIt() {
        val e = failsWith<IOException> { auth(FakeHttp(FakeHttp.ok("""{"idToken":"secret"}"""))).tokens() }
        assertFalse(e.toString().contains("secret"))
    }
}
