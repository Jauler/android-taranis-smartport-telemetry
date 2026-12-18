package crazydude.com.telemetry.operation.monitors

import crazydude.com.telemetry.operation.Command
import crazydude.com.telemetry.operation.Event
import crazydude.com.telemetry.operation.Flight
import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.LinkStatus
import crazydude.com.telemetry.operation.Sample

/**
 * Connection events, and the automatic reconnection of a lost link: a first attempt
 * [RETRY_AFTER_MS] after the loss, again after each failure, until [GIVE_UP_AFTER_MS].
 *
 * A live flight whose link stays lost for [lostFlightLimitMs] (an hour) is asked to end
 * ([Command.EndLostFlight]): the flight was forgotten, its data is old, and a reconnection days
 * later should not continue it.
 *
 * @param lostFlightLimitMs how long a lost flight is kept
 * @param canReconnect whether the lost link can and may be reconnected (a Bluetooth link with the
 * setting on); asked when the link is lost
 */
class LinkMonitor(
    private val lostFlightLimitMs: () -> Long = { LOST_FLIGHT_LIMIT_MS },
    private val canReconnect: () -> Boolean
) : FlightOperation.Monitor {

    private var lostAtMs = NONE
    private var lastAttemptMs = NONE
    private var attempting = false
    /** The end of the lost flight was asked for, since the link status last changed. */
    private var endAsked = false

    override fun onFlightChanged() {
        stopReconnecting()
        endAsked = false
    }

    override fun check(pass: FlightOperation.Pass) {
        if (pass.sample is Sample.Link) endAsked = false
        when (val sample = pass.sample) {
            is Sample.Link -> when (sample.status) {
                LinkStatus.CONNECTED -> {
                    stopReconnecting()
                    pass.emit(Event.Connected)
                }
                LinkStatus.LOST -> {
                    pass.emit(Event.LinkLost)
                    if (lostAtMs == NONE && canReconnect()) {
                        lostAtMs = pass.nowMs
                        lastAttemptMs = pass.nowMs
                    }
                }
                LinkStatus.FAILED -> {
                    pass.emit(Event.ConnectionFailed)
                    if (attempting) {
                        attempting = false
                        lastAttemptMs = pass.nowMs
                    }
                }
                LinkStatus.DISCONNECTED -> {
                    stopReconnecting()
                    pass.emit(Event.Disconnected)
                }
            }
            is Sample.Protocol -> pass.emit(Event.ProtocolDetected(sample.name))
            is Sample.Heartbeat -> {
                val flight = pass.flight
                if (!endAsked && flight != null && lostTooLong(flight, pass.nowMs, lostFlightLimitMs())) {
                    endAsked = true
                    pass.command(Command.EndLostFlight)
                }
                if (lostAtMs == NONE || attempting) return
                val now = sample.nowMs
                if (now - lostAtMs >= GIVE_UP_AFTER_MS) {
                    stopReconnecting()
                } else if (now - lastAttemptMs >= RETRY_AFTER_MS) {
                    attempting = true
                    lastAttemptMs = now
                    pass.emit(Event.Reconnecting)
                    pass.command(Command.Reconnect)
                }
            }
            else -> return
        }
    }

    private fun stopReconnecting() {
        lostAtMs = NONE
        lastAttemptMs = NONE
        attempting = false
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        const val RETRY_AFTER_MS = 5_000L
        const val GIVE_UP_AFTER_MS = 21_000L
        const val LOST_FLIGHT_LIMIT_MS = 60 * 60_000L

        /**
         * Whether [flight] is a live flight whose link is lost (or a reconnection failed since),
         * and has been for [limitMs] at [nowMs]. Decides when to ask for the end, and is checked
         * again by whoever ends it.
         */
        fun lostTooLong(flight: Flight, nowMs: Long, limitMs: Long): Boolean =
            flight.kind == Flight.Kind.LIVE &&
                (flight.link == LinkStatus.LOST || flight.link == LinkStatus.FAILED) &&
                flight.lostSinceMs != Long.MIN_VALUE &&
                nowMs - flight.lostSinceMs >= limitMs
    }
}
