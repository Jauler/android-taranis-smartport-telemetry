package crazydude.com.telemetry.maps

import android.os.Bundle

interface MapWrapper {
    var mapType: Int
    var isMyLocationEnabled: Boolean

    fun initialized() : Boolean
    fun getMyLocation(): Position?

    fun moveCamera(position: Position)
    fun moveCamera(position: Position, zoom: Float)
    fun addMarker(icon: Int, color: Int, position: Position): MapMarker
    fun addMarker(icon: Int, position: Position): MapMarker
    fun addPolyline(width: Float, color: Int, vararg points: Position): MapLine
    fun setOnCameraMoveStartedListener(function: () -> Unit)
    fun addPolyline(color: Int): MapLine
    /** A short, heavier line which marks a stretch of another line. */
    fun addMarkLine(color: Int, from: Position, to: Position): MapLine
    fun addLabel(text: String, position: Position): MapLabel
    /** The filled areas (drone zones), drawn over the map, under lines and markers; replaces the last ones. */
    fun setAreas(areas: List<MapArea>)
    /** A tap on the map that nothing on it (a marker) took. */
    fun setOnMapTapListener(listener: (Position) -> Unit)

    fun getMapOrientation(): Float
    fun resetMapOrientation()
    fun invalidate()

    fun onCreate(bundle: Bundle?)
    fun onResume()
    fun onPause()
    fun onLowMemory()
    fun onStart()
    fun onStop()
    fun onDestroy()
    fun onSaveInstanceState(outState: Bundle?)
    fun setPadding(left: Int, top: Int, right: Int, bottom: Int)
}