package crazydude.com.telemetry.vectoring

/** The vectoring settings the guidance follows. */
data class VectoringSettings(
    /** How far along the line, ahead of the aircraft's closest point, the heading points. */
    val pushM: Double = 300.0,
    /** How far the aircraft must move against the direction for it to change. */
    val reversalM: Double = 150.0,
    /** How long the aircraft must keep moving against the direction for it to change. */
    val reversalMs: Long = 10_000,
    /** The least distance along the line, either side of the last point, searched first. */
    val windowM: Double = 200.0,
    /** How much nearer a point outside the window must be to be taken instead. */
    val jumpMarginM: Double = 500.0,
    /** The longest silence while following the line. */
    val reassuranceMs: Long = 30_000,
    /** How long without a position before there is no position: long enough that the warning is real. */
    val noPositionMs: Long = 30_000
)
