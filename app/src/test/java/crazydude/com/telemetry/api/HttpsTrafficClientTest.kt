package crazydude.com.telemetry.api

import crazydude.com.telemetry.maps.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.Locale

class HttpsTrafficClientTest {

    private val sample by lazy { javaClass.getResource("/traffic/https_sample.json")!!.readText() }
    private val row = """["ABC123","NET","ADS-B","JET",1700000000,10.5,20.25,900,-2,0,0,270,100,"AIRBORNE",0.0,"TEST1"]"""

    private fun client(http: Http) =
        HttpsTrafficClient(FakeHttp.account, FirebaseAuth(FakeHttp.account, http, MemoryTokenStore(), { 0 }), http)

    private fun unreadable(text: String) {
        try {
            HttpsTrafficClient.parse(text)
        } catch (e: IOException) {
            return
        }
        fail("taken for an answer: $text")
    }

    @Test
    fun asksForTheAircraftAroundThePilot() {
        val http = FakeHttp(FakeHttp.login(1), FakeHttp.ok("[$row]"))
        assertEquals("TEST1", client(http).fetch(Position(0.0, 0.0), 111_320.0).single().callSign)
        val request = http.requests[1]
        assertEquals(
            "https://traffic.example.com/v1/traffic?viewport=-1.00000,-1.00000,1.00000,1.00000&show_grounded=true&uid=uid1",
            request.url
        )
        assertNull(request.body)
        assertEquals("Bearer id1", request.headers["Authorization"])
        assertEquals("test-agent", request.headers["User-Agent"])
        assertEquals("no-cache", request.headers["Pragma"])
    }

    @Test
    fun aUrlMayHaveAQueryOfItsOwn() {
        val account = FakeHttp.account.copy(url = "https://traffic.example.com/get?feed=all")
        val http = FakeHttp(FakeHttp.login(1), FakeHttp.ok("[]"))
        HttpsTrafficClient(account, FirebaseAuth(account, http, MemoryTokenStore(), { 0 }), http).fetch(Position(0.0, 0.0), 1000.0)
        assertTrue(http.requests[1].url.startsWith("https://traffic.example.com/get?feed=all&viewport="))
    }

    @Test
    fun theViewportIsWiderInTheNorthAndStaysOnTheGlobe() {
        val default = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)  // a decimal comma must not get in
            assertEquals(
                "viewport=59.00000,8.00000,61.00000,12.00000&show_grounded=true&uid=a%20b",
                HttpsTrafficClient.query(Position(60.0, 10.0), 111_320.0, "a b")
            )
            assertTrue(HttpsTrafficClient.query(Position(89.9, 179.0), 111_320.0, "u").contains(",90.00000,180.00000&"))
        } finally {
            Locale.setDefault(default)
        }
    }

    @Test
    fun aRefusedTokenIsRenewedOnce() {
        val http = FakeHttp(FakeHttp.login(1), Http.Response(401, ByteArray(0)), FakeHttp.refreshed(2), FakeHttp.ok("[$row]"))
        assertEquals(1, client(http).fetch(Position(0.0, 0.0), 1000.0).size)
        assertEquals("Bearer id2", http.requests[3].headers["Authorization"])
    }

    @Test
    fun aTokenRefusedAgainAndServerErrorsFail() {
        val refused = Http.Response(403, ByteArray(0))
        for (http in listOf(
            FakeHttp(FakeHttp.login(1), refused, FakeHttp.refreshed(2), refused),
            FakeHttp(FakeHttp.login(1), Http.Response(502, ByteArray(0)))
        )) {
            try {
                client(http).fetch(Position(0.0, 0.0), 1000.0)
                fail("no exception")
            } catch (e: HttpStatusException) {
            }
            assertTrue(http.answers.isEmpty())
        }
    }

    @Test
    fun readsTheSample() {
        val traffic = HttpsTrafficClient.parse(sample)
        assertEquals(42, traffic.size)
        assertEquals(7, traffic.count { it.grounded })
        val a = traffic.first { it.callSign == "LOT7LK" }
        assertEquals("48ADA9", a.id)
        assertEquals("JET", a.aircraftType)
        assertEquals(1798022874L, a.lastUpdate)
        assertEquals(55.20115, a.lat, 1e-9)
        assertEquals(23.69198, a.lon, 1e-9)
        assertEquals(10667.0, a.altitude!!, 0.0)
        assertEquals(0.0, a.verticalRate!!, 0.0)
        assertEquals(1205.0, a.accuracy!!, 0.0)
        assertEquals(2.0, a.course!!, 0.0)
        assertEquals(241.0, a.groundSpeed!!, 0.0)
        assertFalse(a.grounded)
    }

    @Test
    fun readsTheOtherFormsOfTheAnswer() {
        val o = """{"id":"X1","aircraftType":"GLIDER","lastUpdate":1700000000,"latitude":"1.5","longitude":2,"altitude":null,""" +
                """"groundSpeed":30,"course":90,"status":" grounded ","callSign":"  G1 ","verticalRate":1}"""
        val a = HttpsTrafficClient.parse("[$o]").single()
        assertEquals("X1", a.id)
        assertEquals(1.5, a.lat, 0.0)
        assertNull(a.altitude)
        assertNull(a.accuracy)
        assertEquals("G1", a.callSign)
        assertTrue(a.grounded)
        assertEquals(1, HttpsTrafficClient.parse(o).size)
        assertEquals(2, HttpsTrafficClient.parse("""{"traffic":[$o,$row]}""").size)
        assertEquals(1, HttpsTrafficClient.parse("""["batch-7",$row]""").size)
        assertEquals(0, HttpsTrafficClient.parse("[]").size)
        assertEquals(0, HttpsTrafficClient.parse("""["batch-7"]""").size)
        assertEquals(0, HttpsTrafficClient.parse("""{"traffic":[]}""").size)
    }

    @Test
    fun leavesOutRowsWithoutAPositionAndKnowsAnUnknownAltitude() {
        val noPosition = row.replace("10.5", "null")
        val short = """["X",1,2]"""
        val unknown = row.replace("900", "-9753.3")
        val traffic = HttpsTrafficClient.parse("[$noPosition,$short,$unknown]")
        assertEquals(1, traffic.size)
        assertNull(traffic[0].altitude)
    }

    @Test
    fun anythingElseIsNoEmptySky() {
        unreadable("<html>Service unavailable</html>")
        unreadable("")
        unreadable("[$row,")
        unreadable("""{"error":"quota"}""")
        unreadable("""[["X",1,2]]""")
    }

    @Test
    fun theAccountIsCompleteOnlyWithEveryField() {
        val a = FakeHttp.account
        assertNull(a.problem())
        assertEquals("user-agent missing", a.copy(userAgent = " ").problem())
        assertEquals("username, password, URL, API key, user-agent missing", HttpsTrafficAccount().problem())
        assertEquals("URL must be a https:// address", a.copy(url = "http://traffic.example.com").problem())
        assertEquals("URL must be a https:// address", a.copy(url = "traffic.example.com").problem())
        assertTrue(a.copy(userAgent = "ąžuolas").problem() != null)
        assertFalse(a.toString().contains("pass word"))
    }
}
