package app.kite.core

object RainRadar {
    private const val endpoint = "https://api.rainviewer.com/public/weather-maps.json"
    private const val tiles = "https://tilecache.rainviewer.com"
    // Current frames use opaque hexadecimal IDs. Older frames used numeric path segments.
    private val pathPattern = Regex("/v2/radar/[0-9a-fA-F]{1,64}")
    private val client = Http.client(8)
    const val TILE_SIZE = 512
    const val MAX_TILE_ZOOM = 7

    data class Frame(val timestamp: Long, val path: String, val forecastRun: Long? = null) {
        val forecast get() = forecastRun != null
        val chmiImage get() = forecast || path.startsWith("chmi:")
        val template: String get() = "$tiles$path/$TILE_SIZE/{z}/{x}/{y}/2/1_1.png"
    }

    suspend fun latest(): List<Frame> =
        Http.getOrNull(endpoint, client = client)?.takeIf { it.ok }?.let { parse(it.body) }.orEmpty()

    internal fun parse(data: ByteArray): List<Frame> {
        val root = Json.obj(data) ?: return emptyList()
        if (root["host"] != tiles) return emptyList()
        return root["radar"].asMap()?.get("past").asMaps().orEmpty().mapNotNull { item ->
            val time = item["time"].long()?.takeIf { it > 0 } ?: return@mapNotNull null
            val path = (item["path"] as? String)?.takeIf(pathPattern::matches) ?: return@mapNotNull null
            Frame(time * 1000, path)
        }.distinctBy { it.timestamp }.sortedBy { it.timestamp }.takeLast(13)
    }
}
