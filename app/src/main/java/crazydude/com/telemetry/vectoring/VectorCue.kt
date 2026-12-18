package crazydude.com.telemetry.vectoring

/**
 * Something vectoring tells the pilot. Distances in metres, headings in degrees (5 to 360, by 5).
 *
 * The guidance ([Heading], [Reassurance]) also tells [losAltitudeM]: the lowest altitude with a
 * free radio line of sight to the antenna, in whole metres rounded up, measured as the terrain
 * readouts measure it (above the takeoff point or sea level, as set); null if not known.
 */
sealed class VectorCue {
    /** The heading to fly; [offLineM]: the distance from the line, when far from it. */
    data class Heading(val headingDeg: Int, val offLineM: Int?, val losAltitudeM: Int? = null) : VectorCue()

    /** After a long silence: the heading, and how far it is along the line to its end in the current direction. */
    data class Reassurance(val headingDeg: Int, val offLineM: Int?, val leftM: Int, val losAltitudeM: Int? = null) : VectorCue()

    /** The aircraft reported that it is armed: guidance along [planName] starts, forward. */
    data class Armed(val planName: String) : VectorCue()

    /** The direction changed to backward along the line; [leftM] to its start. */
    data class Returning(val leftM: Int) : VectorCue()

    /** The direction changed to forward along the line; [leftM] to its end. */
    data class Resuming(val leftM: Int) : VectorCue()

    /** Going forward, the end of the line is near. */
    object RouteComplete : VectorCue()

    /** Going backward, the start of the line is near. */
    object RouteStart : VectorCue()

    /** No fix has come for the no-position time. */
    object NoPosition : VectorCue()
}
