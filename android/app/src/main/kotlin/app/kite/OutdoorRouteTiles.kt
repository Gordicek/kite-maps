package app.kite

import app.kite.core.Http
import app.kite.core.Json
import app.kite.core.LatLng
import app.kite.core.asMap
import app.kite.core.asMaps
import app.kite.core.isWebMercatorCoordinate
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.*

/** Waymarked Trails publishes clipped route geometry in EPSG:3857 at zoom 12. */
internal object OutdoorRouteTiles {
    private const val TILE_COUNT = 4096
    private const val RADIUS = 6378137.0
    const val MIN_ZOOM = 12.8
    const val LABEL_ZOOM = 14.3
    const val WIDTH = """["interpolate",["linear"],["zoom"],12,1.8,16,3.8,20,5.6]"""

    enum class Mode(val host: String, val raster: String) {
        HIKING("hiking", OpenMapStyle.HIKING),
        CYCLING("cycling", OpenMapStyle.CYCLING);

        val source get() = "$raster-vector"
        val labels get() = "$source-labels"
        val enabled get() = if (this == HIKING) AppSettings.hikingTrails else AppSettings.bikeTrails
    }

    data class Tile(val x: Int, val y: Int)

    fun covering(center: LatLng, corners: List<LatLng>): List<Tile> {
        if (!center.isWebMercatorCoordinate() || corners.size != 4 || corners.any { !it.isWebMercatorCoordinate() }) return emptyList()
        fun x(lng: Double): Int = floor((lng + 180.0) / 360.0 * TILE_COUNT).toInt()
        fun y(lat: Double): Int = floor((1.0 - asinh(tan(Math.toRadians(lat))) / PI) / 2.0 * TILE_COUNT)
            .toInt().coerceIn(0, TILE_COUNT - 1)
        val xs = (corners + center).map { point -> x(center.lng + (point.lng - center.lng + 540.0) % 360.0 - 180.0) }
        val ys = (corners + center).map { y(it.lat) }
        val left = xs.min()
        val right = xs.max()
        val top = ys.min()
        val bottom = ys.max()
        if ((right - left + 1) * (bottom - top + 1) > 9) return emptyList()
        return (left..right).flatMap { col -> (top..bottom).map { row -> Tile(Math.floorMod(col, TILE_COUNT), row) } }
    }

    private val client by lazy { Http.client(7) }

    suspend fun fetch(mode: Mode, tile: Tile): List<Feature>? {
        val url = "https://${mode.host}.waymarkedtrails.org/api/v1/tiles/12/${tile.x}/${tile.y}.json"
        val result = Http.getOrNull(url, headers = mapOf("User-Agent" to "KiteMaps/${BuildConfig.VERSION_NAME}"), client = client)
        return result?.takeIf { it.ok }?.let { parse(it.body) }
    }

    private val encodedRef = Regex("(?:[0-9a-fA-F]{4}){1,12}")
    private val colors = setOf("red", "blue", "green", "yellow", "orange", "purple", "black", "white", "brown")

    private fun routeRef(shield: String): String? {
        val parts = shield.split('_')
        val encoded = when (parts.firstOrNull()) {
            "ref" -> parts.getOrNull(2)
            "osmc" -> parts.getOrNull(3)
            else -> null
        }
        return encoded?.takeIf(encodedRef::matches)?.chunked(4)
            ?.map { it.toInt(16).toChar() }?.joinToString("")
            ?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
    }

    fun parse(body: ByteArray): List<Feature>? {
        val root = Json.obj(body) ?: return null
        if (root["type"] != "FeatureCollection") return null
        val rows = root["features"].asMaps() ?: return null
        return rows.flatMap { row ->
            val geometry = row["geometry"].asMap() ?: return@flatMap emptyList()
            val properties = row["properties"].asMap() ?: return@flatMap emptyList()
            if (properties["type"] != "way") return@flatMap emptyList()
            val shields = (properties["shields"] as? List<*>)?.filterIsInstance<String>().orEmpty()
            val color = shields.firstNotNullOfOrNull { shield ->
                shield.split('_').getOrNull(2)?.substringBefore('-')?.takeIf { it in colors }
            }
            val ref = shields.firstNotNullOfOrNull(::routeRef)
            val coordinates = geometry["coordinates"] as? List<*> ?: return@flatMap emptyList()
            val lines = when (geometry["type"]) {
                "LineString" -> listOf(coordinates)
                "MultiLineString" -> coordinates.filterIsInstance<List<*>>()
                else -> emptyList()
            }
            lines.mapNotNull { line ->
                val points = line.mapNotNull point@{ raw ->
                    val pair = raw as? List<*> ?: return@point null
                    val east = (pair.getOrNull(0) as? Number)?.toDouble() ?: return@point null
                    val north = (pair.getOrNull(1) as? Number)?.toDouble() ?: return@point null
                    val at = LatLng(Math.toDegrees(atan(sinh(north / RADIUS))), Math.toDegrees(east / RADIUS))
                    at.takeIf(LatLng::isWebMercatorCoordinate)?.let { Point.fromLngLat(it.lng, it.lat) }
                }
                if (points.size < 2) null else Feature.fromGeometry(LineString.fromLngLats(points)).apply {
                    if (color != null) addStringProperty("trailColor", color)
                    if (ref != null) addStringProperty("label", ref)
                    else if (color != null) addStringProperty("label", "━")
                }
            }
        }
    }

    fun paint(mode: Mode, dark: Boolean): String {
        if (mode == Mode.CYCLING) return if (dark) """["literal","#71D9E7"]""" else """["literal","#006C86"]"""
        val palette = if (dark) listOf("#FF827B", "#8BBEFF", "#83D88F", "#F8D56E", "#FFAF70", "#D5ADFA", "#D4DBE1", "#F4F5ED", "#DAB096")
        else listOf("#B82F30", "#235EB4", "#237846", "#986400", "#AD4D13", "#7837A2", "#39434A", "#677784", "#855C43")
        val branches = colors.zip(palette).joinToString(",") { (name, value) -> "\"$name\",\"$value\"" }
        return """["match",["get","trailColor"],$branches,"${if (dark) "#9ADD9D" else "#39774C"}"]"""
    }
}
