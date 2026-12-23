package crazydude.com.telemetry.operation

import crazydude.com.telemetry.vectoring.VectorCue

/** Something that happened, raised by a monitor and delivered once to each subscriber. */
sealed class Event {
    object Connected : Event()
    data class ProtocolDetected(val name: String) : Event()
    object ConnectionFailed : Event()
    /** The link was lost, not by the user. The flight goes on. */
    object LinkLost : Event()
    /** An automatic reconnection is being tried. */
    object Reconnecting : Event()
    /** The user disconnected: the flight is over. */
    object Disconnected : Event()
    /** An aircraft is close to the drone. */
    data class TrafficWarning(val aircraft: Aircraft, val distanceMeters: Double, val bearingDeg: Double) : Event()
    /**
     * Traffic data stopped coming from [sources]; [all]: no source brings any now. [inFlight]: a
     * live flight is on (then it is said, not only shown).
     */
    data class TrafficLost(val sources: Set<TrafficSource>, val all: Boolean, val inFlight: Boolean) : Event()
    /** Traffic data comes again from [sources]; [all]: from every source which is on. */
    data class TrafficRestored(val sources: Set<TrafficSource>, val all: Boolean, val inFlight: Boolean) : Event()
    /** The drone is in a zone where flying is prohibited or needs an authorisation (the strictest one). */
    data class ZoneWarning(val zone: Zone) : Event()
    /** Vectoring tells the pilot something. */
    data class Vector(val cue: VectorCue) : Event()
}

/** What a monitor asks Ingestion to do. */
sealed class Command {
    /** Connect again to the link that was lost. */
    object Reconnect : Command()
    /**
     * End the live flight: its link has been lost for too long. Whoever ends it checks first that
     * it is still lost ([crazydude.com.telemetry.operation.monitors.LinkMonitor.lostTooLong]).
     */
    object EndLostFlight : Command()
}
