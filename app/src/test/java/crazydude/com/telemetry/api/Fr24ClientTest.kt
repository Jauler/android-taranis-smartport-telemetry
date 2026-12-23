package crazydude.com.telemetry.api

import crazydude.com.telemetry.proto.fr24.Flight
import crazydude.com.telemetry.proto.fr24.LiveFeedResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer

class Fr24ClientTest {

    private fun frame(flag: Int, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(5 + payload.size).put(flag.toByte()).putInt(payload.size).put(payload).array()

    @Test
    fun noFlightsIsNotAnError() {
        val one = LiveFeedResponse.newBuilder().addFlightsList(Flight.newBuilder().setFlightid(7)).build().toByteArray()
        assertEquals(7, Fr24Client.decodeResponse(frame(0, one) + frame(0x80, "grpc-status:0".toByteArray())).single().flightid)
        assertTrue(Fr24Client.decodeResponse(frame(0, ByteArray(0))).isEmpty())
    }

    @Test
    fun anErrorOrACutAnswerIsNotNoFlights() {
        for (data in listOf(ByteArray(0), frame(0x80, "grpc-status:14".toByteArray()), frame(0, ByteArray(9)).copyOf(8))) {
            try {
                Fr24Client.decodeResponse(data)
                fail("taken for an answer")
            } catch (e: IOException) {
            }
        }
    }
}
