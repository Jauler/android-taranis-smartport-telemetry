package crazydude.com.telemetry.api

/** Answers with what is queued, in order, and keeps the requests; an exception is thrown. */
class FakeHttp(vararg answers: Any) : Http {
    class Request(val url: String, val headers: Map<String, String>, val body: String?)

    val answers = answers.toMutableList()
    val requests = ArrayList<Request>()

    override fun request(url: String, headers: Map<String, String>, body: ByteArray?): Http.Response {
        requests.add(Request(url, headers, body?.toString(Charsets.UTF_8)))
        val answer = answers.removeAt(0)
        if (answer is Exception) throw answer
        return answer as Http.Response
    }

    companion object {
        val account = HttpsTrafficAccount("pilot@example.com", "pass word", "https://traffic.example.com/v1/traffic", "KEY1", "test-agent")

        fun ok(body: String) = Http.Response(200, body.toByteArray())
        fun error(code: Int, message: String) = Http.Response(code, """{"error":{"code":$code,"message":"$message"}}""".toByteArray())
        fun login(n: Int, expiresIn: Int = 3600) =
            ok("""{"idToken":"id$n","refreshToken":"refresh$n","localId":"uid1","expiresIn":"$expiresIn"}""")
        fun refreshed(n: Int) = ok("""{"id_token":"id$n","refresh_token":"refresh$n","user_id":"uid1","expires_in":"3600"}""")
    }
}

class MemoryTokenStore : FirebaseAuth.TokenStore {
    var account: HttpsTrafficAccount? = null
    var tokens: FirebaseAuth.Tokens? = null
    override fun load(account: HttpsTrafficAccount) = if (account == this.account) tokens else null
    override fun save(account: HttpsTrafficAccount, tokens: FirebaseAuth.Tokens?) {
        this.account = account
        this.tokens = tokens
    }
}
