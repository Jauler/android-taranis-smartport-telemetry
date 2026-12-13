package crazydude.com.telemetry.maps.osm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import crazydude.com.telemetry.maps.MapArea
import org.osmdroid.tileprovider.ExpirableBitmapDrawable
import org.osmdroid.tileprovider.MapTileProviderArray
import org.osmdroid.tileprovider.modules.MapTileModuleProviderBase
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.MapTileIndex
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Filled areas drawn as map tiles, on background threads: once per tile, then panned and zoomed
 * like any tile layer. Drawn as overlays (osmdroid Polygon), hundreds of zones with tens of
 * thousands of points are projected and clipped again on every frame: 200 ms a frame on an old
 * tablet. Tiles are kept in memory only.
 */
class AreaTileProvider private constructor(private val module: Module) :
    MapTileProviderArray(TILE_SOURCE, null, arrayOf<MapTileModuleProviderBase>(module)) {

    constructor() : this(Module())

    /** Replaces the areas; drawn in list order, the last on top. */
    fun setAreas(areas: List<MapArea>) {
        module.setAreas(areas)
        clearTileCache()
    }

    private class Indexed(val area: MapArea, val south: Double, val north: Double, val west: Double, val east: Double)

    private class Module : MapTileModuleProviderBase(2, 64) {

        @Volatile
        private var areas: List<Indexed> = emptyList()

        fun setAreas(list: List<MapArea>) {
            areas = list.map { area ->
                var s = 90.0; var n = -90.0; var w = 180.0; var e = -180.0
                for (polygon in area.polygons) for (p in polygon.firstOrNull() ?: continue) {
                    if (p.lat < s) s = p.lat
                    if (p.lat > n) n = p.lat
                    if (p.lon < w) w = p.lon
                    if (p.lon > e) e = p.lon
                }
                Indexed(area, s, n, w, e)
            }
        }

        override fun getName() = "Areas"
        override fun getThreadGroupName() = "areas"
        override fun getUsesDataConnection() = false
        override fun getMinimumZoomLevel() = 0
        override fun getMaximumZoomLevel() = MAX_ZOOM
        override fun setTileSource(tileSource: ITileSource?) {}

        override fun getTileLoader(): TileLoader = Loader()

        private inner class Loader : TileLoader() {
            override fun loadTile(pMapTileIndex: Long): Drawable = render(pMapTileIndex, areas)
        }
    }

    companion object {
        private const val TILE = 256
        private const val MAX_ZOOM = 22
        /** Web Mercator ends at about 85 degrees. */
        private const val MAX_LAT = 85.0
        private val TILE_SOURCE = XYTileSource("areas", 0, MAX_ZOOM, TILE, ".png", arrayOf())

        /** A tile with nothing on it: never null, a null tile would be asked for again and again. */
        private val EMPTY = ExpirableBitmapDrawable(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))

        private fun render(index: Long, areas: List<Indexed>): Drawable {
            val zoom = MapTileIndex.getZoom(index)
            val tx = MapTileIndex.getX(index)
            val ty = MapTileIndex.getY(index)
            val n = Math.pow(2.0, zoom.toDouble())
            val world = TILE * n
            // the tile's bounds, a little wider for the outline's width
            val margin = 4.0 / TILE
            val west = (tx - margin) / n * 360.0 - 180.0
            val east = (tx + 1 + margin) / n * 360.0 - 180.0
            val north = Math.toDegrees(atan(sinh(PI * (1 - 2 * (ty - margin) / n))))
            val south = Math.toDegrees(atan(sinh(PI * (1 - 2 * (ty + 1 + margin) / n))))
            val visible = areas.filter { it.north >= south && it.south <= north && it.east >= west && it.west <= east }
            if (visible.isEmpty()) return EMPTY

            val originX = tx.toDouble() * TILE
            val originY = ty.toDouble() * TILE
            val bitmap = Bitmap.createBitmap(TILE, TILE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val fill = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
            val stroke = Paint().apply { style = Paint.Style.STROKE; isAntiAlias = true; strokeWidth = 3f }
            val path = Path()
            for (indexed in visible) {
                path.rewind()
                path.fillType = Path.FillType.EVEN_ODD
                for (polygon in indexed.area.polygons) for (ring in polygon) {
                    ring.forEachIndexed { i, p ->
                        val lat = Math.toRadians(p.lat.coerceIn(-MAX_LAT, MAX_LAT))
                        val x = ((p.lon + 180.0) / 360.0 * world - originX).toFloat()
                        val y = ((1.0 - ln(tan(lat) + 1.0 / cos(lat)) / PI) / 2.0 * world - originY).toFloat()
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    path.close()
                }
                if (indexed.area.fillColor ushr 24 != 0) {
                    fill.color = indexed.area.fillColor
                    canvas.drawPath(path, fill)
                }
                if (indexed.area.strokeColor ushr 24 != 0) {
                    stroke.color = indexed.area.strokeColor
                    canvas.drawPath(path, stroke)
                }
            }
            return ExpirableBitmapDrawable(bitmap)
        }
    }
}
