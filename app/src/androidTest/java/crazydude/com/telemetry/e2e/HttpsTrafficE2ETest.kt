package crazydude.com.telemetry.e2e

import android.content.Context
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import crazydude.com.telemetry.api.FirebaseAuth
import crazydude.com.telemetry.api.HttpsTrafficAccount
import crazydude.com.telemetry.ingestion.HttpsTrafficSource
import crazydude.com.telemetry.manager.HttpsTrafficStore
import crazydude.com.telemetry.maps.Position
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TrafficSource
import crazydude.com.telemetry.service.DataService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The HTTPS traffic source in the running service: its account in the phone's keystore, a login
 * and fetches over HTTP from a mock provider in the test. The settings are put back afterwards.
 */
@RunWith(AndroidJUnit4::class)
class HttpsTrafficE2ETest {

    /** Login and aircraft on one port. */
    private class MockProvider : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${server.localPort}"
        /** "login", "refresh" or "traffic", in the order they came. */
        val requests = CopyOnWriteArrayList<String>()
        val userAgents = CopyOnWriteArrayList<String>()
        @Volatile var password = PASSWORD
        /** The only token accepted for the aircraft; a login or a refresh issues it. */
        @Volatile var token = "token1"

        init {
            Thread {
                try {
                    while (true) server.accept().use { serve(it) }
                } catch (e: Exception) {
                    // closed
                }
            }.start()
        }

        private fun serve(socket: Socket) {
            val input = socket.getInputStream().bufferedReader()
            val path = (input.readLine() ?: return).split(" ")[1]
            val headers = generateSequence { input.readLine().takeIf { !it.isNullOrEmpty() } }
                .associate { it.substringBefore(":").toLowerCase() to it.substringAfter(":").trim() }
            val length = headers["content-length"]?.toInt() ?: 0
            val body = CharArray(length).also { var n = 0; while (n < length) n += input.read(it, n, length - n) }.let { String(it) }
            userAgents.add(headers["user-agent"] ?: "")
            val (code, answer) = when {
                "signInWithPassword" in path -> {
                    requests.add("login")
                    if (body.contains("\"$password\"")) 200 to """{"idToken":"$token","refreshToken":"r","localId":"uid1","expiresIn":"3600"}"""
                    else 400 to """{"error":{"code":400,"message":"INVALID_LOGIN_CREDENTIALS"}}"""
                }
                path.startsWith("/token") -> {
                    requests.add("refresh")
                    200 to """{"id_token":"$token","refresh_token":"r","user_id":"uid1","expires_in":"3600"}"""
                }
                headers["authorization"] != "Bearer $token" -> {
                    requests.add("refused")
                    401 to "{}"
                }
                else -> {
                    requests.add("traffic")
                    200 to """[["ABC123","NET","ADS-B","JET",1700000000,54.95,24.5,900,-2,0,0,270,100,"AIRBORNE",0.0,"TEST1"],""" +
                            """["ABC124","NET","ADS-B","JET",1700000000,54.95,24.6,0,0,0,0,270,0,"GROUNDED",0.0,"TEST2"]]"""
                }
            }
            val bytes = answer.toByteArray()
            socket.getOutputStream().apply {
                write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(bytes)
                flush()
            }
        }

        fun count(kind: String) = requests.count { it == kind }

        override fun close() = server.close()
    }

    private val settings: SharedPreferences by lazy { E2E.context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private val raw: SharedPreferences by lazy { E2E.context.getSharedPreferences(HttpsTrafficStore.FILE, Context.MODE_PRIVATE) }
    private val store by lazy { HttpsTrafficStore(E2E.context) }
    private lateinit var service: DataService
    private lateinit var provider: MockProvider
    private lateinit var account: HttpsTrafficAccount

    private var savedSettings: Map<String, *> = emptyMap<String, Any>()
    private var savedRaw: Map<String, *> = emptyMap<String, Any>()

    @Before
    fun setUp() {
        savedSettings = settings.all.filterKeys { it in KEYS }
        savedRaw = raw.all
        provider = MockProvider()
        account = HttpsTrafficAccount("pilot@example.com", PASSWORD, "${provider.url}/v1/traffic", "KEY1", "test-agent")
        service = E2E.service()
        enable(false)
        settings.edit().putBoolean("fr24_enabled", false).putString("fr24_poll_interval", "5").commit()
        raw.edit().clear().commit()
        E2E.onMain { }
        HttpsTrafficSource.debugAuthUrl = provider.url
        service.operation.submit(Sample.PilotPosition(Position(54.9, 24.5)))
    }

    @After
    fun tearDown() {
        enable(false)
        E2E.waitFor("the source to stop") { feed() == null }
        HttpsTrafficSource.debugAuthUrl = null
        provider.close()
        raw.edit().clear().apply { savedRaw.forEach { (k, v) -> putString(k, v as String) } }.commit()
        settings.edit().apply {
            KEYS.forEach { remove(it) }
            savedSettings.forEach { (k, v) -> if (v is Boolean) putBoolean(k, v) else putString(k, v as String) }
        }.commit()
        E2E.unbind()
    }

    private fun enable(on: Boolean) {
        settings.edit().putBoolean("https_traffic_enabled", on).commit()
    }

    private fun feed() = service.operation.read { _, e -> e.trafficFeeds[TrafficSource.HTTPS] }
    private fun shown() = service.operation.read { _, e -> e.traffic.map { it.callsign } }

    @Test
    fun theAccountAndTheTokensAreKeptEncrypted() {
        store.saveAccount(account)
        store.save(account, FirebaseAuth.Tokens("secret-id", "secret-refresh", "uid1", 5))
        val fresh = HttpsTrafficStore(E2E.context)
        assertEquals(account, fresh.loadAccount())
        assertEquals("secret-refresh", fresh.load(account)!!.refreshToken)
        assertEquals(5L, fresh.load(account)!!.expiresAtMs)
        val file = raw.all.toString()
        for (secret in listOf(PASSWORD, "pilot@example.com", "KEY1", "secret-id", "secret-refresh", "uid1")) assertFalse(file.contains(secret))

        store.saveAccount(account.copy(url = "${provider.url}/v2/traffic"))
        assertNotNull("the login is the same", store.load(account))
        store.saveAccount(account.copy(password = "other"))
        assertFalse(raw.contains(HttpsTrafficStore.KEY_TOKENS))

        raw.edit().putString(HttpsTrafficStore.KEY_ACCOUNT, "bm90IGVuY3J5cHRlZCB3aXRoIG91ciBrZXk=").commit()
        assertTrue(store.isUnreadable())
        assertEquals(HttpsTrafficAccount(), store.loadAccount())
    }

    @Test
    fun logsInOnceAndBringsTheAircraftInTheAir() {
        store.saveAccount(account)
        enable(true)
        E2E.waitFor("the aircraft") { shown() == listOf("TEST1") }
        assertNull(service.httpsTrafficError)
        assertEquals(listOf("login", "traffic"), provider.requests.take(2))
        assertEquals(setOf("test-agent"), provider.userAgents.toSet())

        enable(false)
        E2E.waitFor("the aircraft to go") { shown().isEmpty() }

        // started anew, as after a restart of the app: the tokens kept are used
        enable(true)
        E2E.waitFor("the aircraft again") { shown() == listOf("TEST1") }
        assertEquals(1, provider.count("login"))

        // the server does not accept the token any more
        provider.token = "token2"
        E2E.waitFor("a new token") { provider.count("refresh") == 1 && provider.requests.last() == "traffic" }
        assertEquals(1, provider.count("login"))
        assertEquals(listOf("TEST1"), shown())
    }

    @Test
    fun aRefusedLoginIsNotTriedAgainUntilTheAccountChanges() {
        provider.password = "changed"
        store.saveAccount(account)
        enable(true)
        E2E.waitFor("the refusal") { service.httpsTrafficError?.contains("INVALID_LOGIN_CREDENTIALS") == true }
        E2E.onMain { service.reloadSettings() }  // as when the map screen comes back
        Thread.sleep(7000)
        assertEquals(listOf("login"), provider.requests.toList())
        assertNotNull("on, so that it goes stale and is warned of", feed())
        store.saveAccount(account.copy(password = "changed"))
        E2E.waitFor("the aircraft") { shown() == listOf("TEST1") }
    }

    @Test
    fun anIncompleteAccountSendsNothing() {
        store.saveAccount(account.copy(userAgent = ""))
        enable(true)
        Thread.sleep(7000)
        assertTrue(provider.requests.isEmpty())
        assertNull(feed())
        store.saveAccount(account)
        E2E.waitFor("the aircraft") { shown() == listOf("TEST1") }
    }

    companion object {
        private const val PASSWORD = "pass word"
        private val KEYS = setOf("https_traffic_enabled", "fr24_enabled", "fr24_poll_interval")
    }
}
