package crazydude.com.telemetry.protocol

import crazydude.com.telemetry.integration.CrsfFrames
import crazydude.com.telemetry.protocol.decoder.CrsfDataDecoder.Companion.parseFlightMode
import crazydude.com.telemetry.protocol.decoder.DataDecoder
import crazydude.com.telemetry.protocol.decoder.DataDecoder.Companion.FlyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrsfFlightModeTest {

    @Test
    fun betaflightAddsACharacterWhileDisarmed() {
        for (suffix in listOf("*", "!", "?")) {
            val report = parseFlightMode("AIR$suffix")!!
            assertFalse(report.armed)
            assertEquals(FlyMode.ACRO, report.mode)
        }
        val armed = parseFlightMode("AIR")!!
        assertTrue(armed.armed)
        assertEquals(FlyMode.ACRO, armed.mode)
        assertFalse(parseFlightMode("ANGL*")!!.armed)
        assertEquals(FlyMode.ANGLE, parseFlightMode("ANGL*")!!.mode)
        assertTrue(parseFlightMode("RTH")!!.armed)
        assertEquals(FlyMode.RTH, parseFlightMode("RTH")!!.mode)
    }

    @Test
    fun inavSaysItsDisarmedStates() {
        assertFalse(parseFlightMode("OK")!!.armed)
        assertFalse(parseFlightMode("WAIT")!!.armed)
        assertEquals(FlyMode.ERROR, parseFlightMode("!ERR")!!.mode)
        assertFalse(parseFlightMode("!ERR")!!.armed)
        assertTrue(parseFlightMode("CRUZ")!!.armed)
    }

    @Test
    fun failsafeAloneIsReportedArmedAndWithACharacterDisarmed() {
        val failsafe = parseFlightMode("!FS!")!!
        assertTrue(failsafe.armed)
        assertEquals(FlyMode.FAILSAFE, failsafe.mode)
        // the failsafe switch on the ground
        val onTheGround = parseFlightMode("!FS!*")!!
        assertFalse(onTheGround.armed)
        assertEquals(FlyMode.FAILSAFE, onTheGround.mode)
    }

    @Test
    fun anUnknownModeStillTellsTheArmedState() {
        assertTrue(parseFlightMode("CHIR")!!.armed)
        assertNull(parseFlightMode("CHIR")!!.mode)
        assertFalse(parseFlightMode("LOIT*")!!.armed)
        assertNull(parseFlightMode(""))
        assertNull(parseFlightMode("*"))
        assertNull(parseFlightMode("A\u0001"))
    }

    @Test
    fun theDecoderPassesTheReportOn() {
        val reports = ArrayList<Pair<Boolean, FlyMode?>>()
        val protocol = CrsfProtocol(object : DataDecoder.Companion.DefaultDecodeListener() {
            override fun onFlyModeData(armed: Boolean, heading: Boolean, firstFlightMode: FlyMode?, secondFlightMode: FlyMode?) {
                reports.add(armed to firstFlightMode)
            }
        })
        val frames = listOf("AIR*", "AIR", "!FS!").map { CrsfFrames.flightMode(it) } +
            // the reader looks for frames once it has more bytes than the shortest of them
            List(3) { CrsfFrames.linkStats(-60, 100) }
        frames.forEach { f -> f.forEach { protocol.process(it.toInt() and 0xFF) } }
        assertEquals(listOf(false to FlyMode.ACRO, true to FlyMode.ACRO, true to FlyMode.FAILSAFE), reports)
    }
}
