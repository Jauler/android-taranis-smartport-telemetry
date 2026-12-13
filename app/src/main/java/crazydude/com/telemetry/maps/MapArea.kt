package crazydude.com.telemetry.maps

/** A filled area on the map: each polygon is its outline, then its holes. */
class MapArea(
    val polygons: List<List<List<Position>>>,
    val strokeColor: Int,
    val fillColor: Int
)
