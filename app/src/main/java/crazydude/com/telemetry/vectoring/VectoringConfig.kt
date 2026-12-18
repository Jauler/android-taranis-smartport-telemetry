package crazydude.com.telemetry.vectoring

import crazydude.com.telemetry.maps.Position

/** Vectoring as set in the settings: on or off, the active plan's id, and the settings the guidance follows. */
data class VectoringConfig(
    val enabled: Boolean = false,
    val planId: String? = null,
    val settings: VectoringSettings = VectoringSettings()
)

/** What the map shows of vectoring. */
data class VectoringView(
    val status: Status,
    /** The plan guided along; null with [Status.NO_PLAN]. */
    val planId: String? = null,
    val planName: String? = null,
    val forward: Boolean = true,
    /** While following: the heading to fly, the distance left along the line, and the point the heading points at. */
    val headingDeg: Int? = null,
    val leftM: Int? = null,
    val target: Position? = null
) {
    enum class Status { NO_PLAN, DISARMED, FOLLOWING, NO_POSITION }
}
