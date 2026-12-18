package crazydude.com.telemetry.maps

interface MapMarker {
    var rotation: Float
    var position: Position
    var title: String
    var snippet: String
    fun setIcon(icon: Int, color: Int)
    fun remove()
    /** The icon's centre on the position, not its bottom edge. */
    fun centerAnchor() {}
}