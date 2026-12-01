package app.kite

import android.content.Context
import app.kite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder
import kotlin.math.max
import kotlin.math.min

/**
 * On-device persistent store for offline place search (saved places, recent searches, ambient POIs,
 * and towns/addresses fetched alongside downloaded offline regions) and cached offline routes.
 */
internal object OfflineStore {
    private const val PLACES_FILE = "offline_places_v1.json"
    private const val ROUTES_FILE = "offline_routes_v1.json"
    private const val MAX_PLACES = 1_800
    private const val MAX_ROUTES = 35

    private val lock = Any()
    private var placesLoaded = false
    private var routesLoaded = false
    private val indexedPlaces = LinkedHashMap<String, Place>()
    private val cachedRoutes = ArrayList<OfflineRouter.CachedRoute>()

    private fun ensurePlaces(context: Context) {
        if (placesLoaded) return
        placesLoaded = true
        val file = File(context.filesDir, PLACES_FILE)
        if (!file.exists()) return
        runCatching {
            val decoded = PlaceCodec.decodeList(file.readText())
            for (p in decoded) indexedPlaces[p.id] = p
        }
    }

    private fun ensureRoutes(context: Context) {
        if (routesLoaded) return
        routesLoaded = true
        val file = File(context.filesDir, ROUTES_FILE)
        if (!file.exists()) return
        runCatching {
            val arr = Json.parse(file.readText()).asMaps().orEmpty()
            for (m in arr) {
                val modeName = m["mode"] as? String ?: continue
                val mode = TravelMode.entries.firstOrNull { it.name == modeName } ?: continue
                val summary = (m["summary"] as? String).orEmpty()
                val dist = (m["dist"] as? Number)?.toDouble() ?: continue
                val sec = (m["sec"] as? Number)?.toDouble() ?: continue
                val at = (m["at"] as? Number)?.toLong() ?: 0L
                val pts = (m["poly"] as? List<*>).orEmpty().mapNotNull { pair ->
                    val l = pair as? List<*> ?: return@mapNotNull null
                    val la = (l.getOrNull(0) as? Number)?.toDouble() ?: return@mapNotNull null
                    val ln = (l.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
                    LatLng(la, ln)
                }
                if (pts.size >= 2) {
                    cachedRoutes += OfflineRouter.CachedRoute(mode, summary, dist, sec, pts, at)
                }
            }
        }
    }

    /** Persists discovered places/addresses so they remain searchable offline later. */
    fun indexPlaces(context: Context, places: List<Place>) {
        if (places.isEmpty()) return
        val snapshot: List<Place>
        synchronized(lock) {
            ensurePlaces(context)
            var changed = false
            for (p in places) {
                if (p.name.isBlank()) continue
                indexedPlaces.remove(p.id)
                indexedPlaces[p.id] = p
                changed = true
            }
            while (indexedPlaces.size > MAX_PLACES) {
                val oldest = indexedPlaces.keys.firstOrNull() ?: break
                indexedPlaces.remove(oldest)
            }
            if (!changed) return
            snapshot = indexedPlaces.values.toList()
        }
        runCatching {
            File(context.filesDir, PLACES_FILE).writeText(PlaceCodec.encodeList(snapshot))
        }
    }

    /** Downloads searchable towns, villages, pharmacies, fuel & main street names for an offline map box. */
    suspend fun indexRegion(context: Context, box: Box) = withContext(Dispatchers.IO) {
        val s = box.s.plain()
        val w = box.w.plain()
        val n = box.n.plain()
        val e = box.e.plain()
        val q = "[out:json][timeout:14];(" +
            "node[\"place\"~\"city|town|village|suburb|quarter\"]($s,$w,$n,$e);" +
            "node[\"amenity\"~\"fuel|pharmacy|hospital|parking|supermarket\"]($s,$w,$n,$e);" +
            "way[\"highway\"~\"primary|secondary|tertiary|residential\"][\"name\"]($s,$w,$n,$e);" +
            ");out center 260;"
        val url = "https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8")
        val resp = runCatching { Http.get(url) }.getOrNull() ?: return@withContext
        if (!resp.ok) return@withContext
        val elements = runCatching { Json.obj(resp.body)?.get("elements").asMaps() }.getOrNull().orEmpty()
        val found = elements.mapNotNull { el ->
            val tags = el["tags"].asMap() ?: return@mapNotNull null
            val name = (tags["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val center = el["center"].asMap()
            val lat = (el["lat"] as? Number)?.toDouble() ?: (center?.get("lat") as? Number)?.toDouble() ?: return@mapNotNull null
            val lng = (el["lon"] as? Number)?.toDouble() ?: (center?.get("lon") as? Number)?.toDouble() ?: return@mapNotNull null
            val id = "offline-${el["type"]}-${el["id"]}"
            val cat = (tags["amenity"] as? String) ?: (tags["place"] as? String) ?: if (tags["highway"] != null) "Street" else null
            val addr = listOfNotNull(tags["addr:street"] as? String, tags["addr:city"] as? String).joinToString(", ").ifBlank { null }
            Place(id = id, name = name, location = LatLng(lat, lng), source = "offline", address = addr, category = cat)
        }
        if (found.isNotEmpty()) indexPlaces(context, found)
    }

    /** Searches all saved places, home/work, shortcuts, recents, ambient cache, and indexed offline regions. */
    fun searchLocal(context: Context, query: String, center: LatLng?): List<Place> {
        val s = AppSettings
        val combined = ArrayList<Place>()
        s.home?.let { combined += it.copy(name = "${it.name} (Home / Domov)") }
        s.work?.let { combined += it.copy(name = "${it.name} (Work / Práce)") }
        s.parking?.let { combined += it }
        combined.addAll(s.placeShortcuts)
        combined.addAll(s.saved)
        combined.addAll(s.recentPlaces)
        combined.addAll(AmbientPlacesCache.allPlaces(context))
        synchronized(lock) {
            ensurePlaces(context)
            combined.addAll(indexedPlaces.values)
        }
        return OfflineSearch.search(query, center, combined)
    }

    /** Saves a planned route on disk (downsampled to keep storage tiny) for offline reuse & return trips. */
    fun cacheRoute(context: Context, route: Route) {
        if (route.source == "offline" || route.polyline.size < 2) return
        val simplified = downsample(route.polyline, 420)
        val entry = OfflineRouter.CachedRoute(
            mode = route.mode,
            summary = route.summary.orEmpty(),
            distanceMeters = route.distanceMeters,
            typicalSeconds = route.typicalSeconds,
            polyline = simplified,
            savedAt = System.currentTimeMillis(),
        )
        val snapshot: List<Map<String, Any>>
        synchronized(lock) {
            ensureRoutes(context)
            cachedRoutes.removeAll { existing ->
                existing.mode == entry.mode &&
                    existing.polyline.first().distanceTo(entry.polyline.first()) < 300.0 &&
                    existing.polyline.last().distanceTo(entry.polyline.last()) < 300.0
            }
            cachedRoutes.add(0, entry)
            while (cachedRoutes.size > MAX_ROUTES) cachedRoutes.removeAt(cachedRoutes.lastIndex)
            snapshot = cachedRoutes.map { r ->
                mapOf(
                    "mode" to r.mode.name,
                    "summary" to r.summary,
                    "dist" to r.distanceMeters,
                    "sec" to r.typicalSeconds,
                    "at" to r.savedAt,
                    "poly" to r.polyline.map { listOf(it.lat, it.lng) },
                )
            }
        }
        runCatching {
            File(context.filesDir, ROUTES_FILE).writeText(Json.write(snapshot))
        }
    }

    /** Plans a basic offline route using cached routes (including reversed return trips) or local RoadCache OSM graph. */
    fun planOffline(context: Context, from: LatLng, to: LatLng, mode: TravelMode, via: List<LatLng>): Route {
        val routes = synchronized(lock) {
            ensureRoutes(context)
            cachedRoutes.toList()
        }
        if (via.isEmpty()) {
            OfflineRouter.findCachedRoute(from, to, mode, routes)?.let { return it }
        }
        val pad = 0.04
        val box = Box(
            s = min(from.lat, to.lat) - pad,
            w = min(from.lng, to.lng) - pad,
            n = max(from.lat, to.lat) + pad,
            e = max(from.lng, to.lng) + pad,
        )
        val ways = RoadCache.shared.waysInBox(box)
        return OfflineRouter.buildFallbackRoute(from, to, mode, via, ways)
    }

    private fun downsample(line: List<LatLng>, maxPoints: Int): List<LatLng> {
        if (line.size <= maxPoints) return line
        val out = ArrayList<LatLng>(maxPoints)
        val step = (line.size - 1).toDouble() / (maxPoints - 1)
        for (i in 0 until maxPoints - 1) out += line[(i * step).toInt()]
        out += line.last()
        return out
    }
}
