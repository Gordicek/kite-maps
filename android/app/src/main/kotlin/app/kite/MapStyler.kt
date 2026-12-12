package app.kite

import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*

/**
 * Paints OpenFreeMap Liberty in Kite's colors: a calm Waze-like night palette and the classic day
 * look. While driving, [drive] strips the map down to roads and names. The same as the iPhone app.
 */
object MapStyler {
    class Palette(
        val land: Int, val water: Int, val park: Int, val pitch: Int, val landuse: Int, val landuseOpacity: Float,
        val building: Int, val buildingOutline: Int,
        val minor: Int, val major: Int, val motorway: Int, val service: Int, val path: Int,
        val casing: Int, val motorwayCasing: Int, val rail: Int, val airport: Int, val runway: Int,
        val label: Int?, val halo: Int?, val roadLabel: Int, val roadHalo: Int, val border: Int,
    )

    private fun c(hex: Long) = (0xFF000000 or hex).toInt()

    // Night: near-black land with quiet roads, so the teal route and the warnings are what you see.
    // Clean slate/amber hierarchy with crisp casings (no murky green stripes).
    val dark = Palette(
        land = c(0x131922), water = c(0x142A3E), park = c(0x182D26), pitch = c(0x182D26), landuse = c(0x161D27), landuseOpacity = 0.45f,
        building = c(0x1D2532), buildingOutline = c(0x273142),
        minor = c(0x2B3544), major = c(0x47556B), motorway = c(0x637694), service = c(0x212936), path = c(0x1E2530),
        casing = c(0x0D1219), motorwayCasing = c(0x0B1017), rail = c(0x28303D), airport = c(0x171E28), runway = c(0x2C3542),
        label = c(0xD5D8DD), halo = c(0x16191F), roadLabel = c(0xC8CDD4), roadHalo = c(0x16191F), border = c(0x5F6977),
    )

    // Day: clean Classic-inspired warm ground, crisp white streets, soft golden primaries and motorways.
    val light = Palette(
        land = c(0xF0EEE7), water = c(0x9FD0E2), park = c(0xC4DBB8), pitch = c(0xCAE1BE), landuse = c(0xEDEAE2), landuseOpacity = 0.85f,
        building = c(0xDDD7CF), buildingOutline = c(0xC7C1B8),
        minor = c(0xFFFFFF), major = c(0xF6DEC0), motorway = c(0xEFC581), service = c(0xFAFAF8), path = c(0xDCDAD4),
        casing = c(0xD3CFC8), motorwayCasing = c(0xC99C57), rail = c(0xC2C6CC), airport = c(0xE5E3DD), runway = c(0xD0CEC8),
        label = null, halo = null, roadLabel = c(0x4E535A), roadHalo = c(0xFFFFFF), border = c(0x9AA0A6),
    )

    private fun scaleHex(hex: String, factor: Double, floorHex: String): String {
        val src = hex.removePrefix("#").toInt(16)
        val floor = floorHex.removePrefix("#").toInt(16)
        val value = listOf(16, 8, 0).fold(0) { acc, shift ->
            val s = (src shr shift) and 255
            val f = (floor shr shift) and 255
            val c = (f + s * factor + 0.5).toInt().coerceIn(0, 255)
            acc or (c shl shift)
        }
        return "#" + value.toString(16).padStart(6, '0').uppercase(java.util.Locale.ROOT)
    }

    fun apply(style: Style, isDark: Boolean, colors: MapPalette) = apply(style.layers, isDark, colors)

    internal fun apply(layers: List<Layer>, isDark: Boolean, colors: MapPalette) {
        val standard = if (isDark) dark else light
        // Always derive OSM colors from the selected MapPalette so switching themes/colors visibly
        // restyles OpenFreeMap (even on Classic or night Horizon palettes, preserving each theme's hue).
        fun hex(field: MapColor): String {
            if (colors.horizon && isDark) {
                return when (field) {
                    MapColor.LAND -> scaleHex(colors[MapColor.LAND], 0.52, "#080C12")
                    MapColor.BUILDINGS -> scaleHex(colors[MapColor.BUILDINGS], 0.58, "#101722")
                    MapColor.STREETS -> scaleHex(colors[MapColor.STREETS], 0.85, "#111824")
                    MapColor.HIGHWAYS -> scaleHex(colors[MapColor.HIGHWAYS], 0.92, "#161E2C")
                    else -> colors[field]
                }
            }
            return colors[field]
        }
        fun color(field: MapColor) = android.graphics.Color.parseColor(hex(field))
        fun mixedHex(a: String, b: String, fraction: Double) =
            android.graphics.Color.parseColor(mixMapColor(a, b, fraction))
        fun mixed(a: MapColor, b: MapColor, fraction: Double) =
            mixedHex(hex(a), hex(b), fraction)

        val landHex = hex(MapColor.LAND)
        val streetHex = hex(MapColor.STREETS)
        val highwayHex = hex(MapColor.HIGHWAYS)
        val land = color(MapColor.LAND)
        val street = color(MapColor.STREETS)
        val parks = color(MapColor.PARKS)
        val buildings = color(MapColor.BUILDINGS)
        val highway = color(MapColor.HIGHWAYS)
        val major = mixedHex(streetHex, highwayHex, if (isDark) 0.52 else 0.46)
        val streetCasing = mixedHex(landHex, if (isDark) "#04060A" else "#9AA3B0", if (isDark) 0.52 else 0.36)
        val motorwayCasing = mixedHex(highwayHex, if (isDark) "#04060A" else "#6E5A3E", if (isDark) 0.55 else 0.32)
        val label = if (isDark) c(0xD5D8DD) else c(0x363D4A)
        val roadLabel = if (isDark) c(0xC8CDD4) else c(0x363D4A)
        val halo = mixedHex(landHex, if (isDark) "#16191F" else "#FFFFFF", if (isDark) 0.72 else 0.82)
        val p = Palette(
            land = land,
            water = color(MapColor.WATER),
            park = parks,
            pitch = mixed(MapColor.PARKS, MapColor.LAND, 0.14),
            landuse = mixedHex(landHex, hex(MapColor.BUILDINGS), if (isDark) 0.16 else 0.12),
            landuseOpacity = standard.landuseOpacity,
            building = buildings,
            buildingOutline = mixed(MapColor.BUILDINGS, MapColor.LAND, if (isDark) 0.38 else 0.44),
            minor = street,
            major = major,
            motorway = highway,
            service = mixed(MapColor.STREETS, MapColor.LAND, if (isDark) 0.24 else 0.12),
            path = mixed(MapColor.STREETS, MapColor.PARKS, if (isDark) 0.36 else 0.32),
            casing = streetCasing,
            motorwayCasing = motorwayCasing,
            rail = mixed(MapColor.STREETS, MapColor.LAND, 0.40),
            airport = mixedHex(landHex, hex(MapColor.BUILDINGS), 0.25),
            runway = mixed(MapColor.STREETS, MapColor.LAND, 0.30),
            label = if (isDark) label else null,
            halo = if (isDark) halo else null,
            roadLabel = roadLabel,
            roadHalo = halo,
            border = standard.border,
        )
        for (layer in layers) {
            val id = layer.id
            if (id.startsWith("vela") || id.startsWith("hr-heat")) continue
            if (id == "natural_earth" || id == "road_area_pattern") { layer.setProperties(visibility(Property.NONE)); continue }
            when (layer) {
                is BackgroundLayer -> layer.setProperties(backgroundColor(p.land))
                is FillLayer -> when (id) {
                    "water" -> layer.setProperties(fillColor(p.water))
                    "park" -> layer.setProperties(fillColor(p.park), fillOutlineColor(p.park), fillOpacity(1f))
                    "landcover_grass", "landcover_wood", "landcover_wetland" -> {
                        runCatching { layer.setProperties(PropertyValue<String?>("fill-pattern", null)) }
                        layer.setProperties(fillColor(p.park), fillOutlineColor(p.park), fillOpacity(0.9f))
                    }
                    "landuse_pitch", "landuse_track" -> layer.setProperties(fillColor(p.pitch))
                    "building" -> layer.setProperties(fillColor(p.building), fillOutlineColor(p.buildingOutline))
                    "aeroway_fill" -> layer.setProperties(fillColor(p.airport))
                    else -> if (id.startsWith("landuse") || id.startsWith("landcover")) layer.setProperties(fillColor(p.landuse), fillOpacity(p.landuseOpacity))
                }
                is FillExtrusionLayer -> if (id == "building-3d") layer.setProperties(
                    fillExtrusionColor(p.building),
                    fillExtrusionOpacity(0.84f),
                )
                is LineLayer -> {
                    when {
                        id.startsWith("waterway") -> layer.setProperties(lineColor(p.water))
                        id == "park_outline" || id.startsWith("landcover") || id.startsWith("park") -> layer.setProperties(visibility(Property.NONE))
                        id.startsWith("aeroway") -> layer.setProperties(lineColor(p.runway))
                        id.startsWith("boundary") -> layer.setProperties(lineColor(p.border))
                        id.contains("rail") -> layer.setProperties(lineColor(p.rail))
                        !(id.startsWith("road_") || id.startsWith("bridge_") || id.startsWith("tunnel_")) -> {}
                        id.contains("casing") -> layer.setProperties(lineColor(if (id.contains("motorway")) p.motorwayCasing else p.casing), lineBlur(0f))
                        id.contains("motorway") -> layer.setProperties(lineColor(p.motorway), lineBlur(0f))
                        id.contains("trunk_primary") -> layer.setProperties(lineColor(p.major), lineBlur(0f))
                        id.contains("service_track") -> layer.setProperties(lineColor(p.service), lineBlur(0f))
                        id.contains("path_pedestrian") -> layer.setProperties(lineColor(p.path), lineBlur(0f))
                        else -> layer.setProperties(lineColor(p.minor), lineBlur(0f))
                    }
                }
                is SymbolLayer -> {
                    if (id.startsWith("highway-name")) {
                        layer.setProperties(textColor(p.roadLabel), textHaloColor(p.roadHalo), textHaloWidth(1.6f))
                    } else if (p.label != null && p.halo != null) {
                        layer.setProperties(textColor(p.label), textHaloColor(p.halo), textHaloWidth(1.3f))
                    }
                }
            }
        }
    }

    private fun clutter(id: String) =
        id.startsWith("poi_") || id == "building" || id == "building-3d" || id.contains("path_pedestrian") ||
            id == "highway-name-path" || id.startsWith("road_one_way_arrow") || id.endsWith("_hatching") ||
            id in setOf("landuse_pitch", "landuse_track", "landuse_cemetery", "landuse_hospital", "landuse_school",
                "aeroway_fill", "aeroway_runway", "aeroway_taxiway", "airport")

    private val savedGuidanceLabels = mutableMapOf<String, List<PropertyValue<*>>>()
    private val savedShieldSpacing = mutableMapOf<String, PropertyValue<*>>()
    private val savedShieldPadding = mutableMapOf<String, PropertyValue<*>>()
    private val savedLineOpacity = mutableMapOf<String, PropertyValue<*>>()

    /** Side streets and service roads: a little quieter while driving, so the roads that matter stand out. */
    private fun sideRoad(id: String) =
        (id.startsWith("road_") || id.startsWith("bridge_") || id.startsWith("tunnel_")) && (id.contains("minor") || id.contains("service_track"))

    /** Forget saved values after a new style loads. */
    fun reset() { savedGuidanceLabels.clear(); savedShieldSpacing.clear(); savedShieldPadding.clear(); savedLineOpacity.clear() }

    /** Strips the map to roads, water, parks and big road names while navigating, and puts it back after. */
    fun drive(style: Style, on: Boolean) {
        for (layer in style.layers) {
            val id = layer.id
            if (id.startsWith("vela") || id.startsWith("hr-heat")) continue
            if (clutter(id)) { layer.setProperties(visibility(if (on) Property.NONE else Property.VISIBLE)); continue }
            if (layer is SymbolLayer && id.contains("shield")) {
                if (savedShieldSpacing[id] == null) {
                    savedShieldSpacing[id] = layer.symbolSpacing
                    savedShieldPadding[id] = layer.iconPadding
                }
                if (on) layer.setProperties(symbolSpacing(900f), iconPadding(30f))
                else { restore(layer, savedShieldSpacing[id]!!); restore(layer, savedShieldPadding[id]!!) }
                continue
            }
            if (layer is LineLayer && sideRoad(id)) {
                if (savedLineOpacity[id] == null) savedLineOpacity[id] = layer.lineOpacity
                if (on) layer.setProperties(lineOpacity(0.6f)) else restore(layer, savedLineOpacity[id]!!)
                continue
            }
        }
    }

    fun guidanceLabels(style: Style, on: Boolean, dark: Boolean) {
        if (!on) {
            savedGuidanceLabels.forEach { (id, properties) ->
                style.getLayer(id)?.let { layer -> properties.forEach { restore(layer, it) } }
            }
            savedGuidanceLabels.clear()
            return
        }
        for (layer in style.layers.filterIsInstance<SymbolLayer>()) {
            val place = layer.sourceLayer == "place"
            val road = layer.sourceLayer == "transportation_name" && !layer.id.contains("shield")
            if (!place && !road) continue
            savedGuidanceLabels.getOrPut(layer.id) { listOf(layer.textSize, layer.textHaloBlur) }
            val size = org.maplibre.android.style.expressions.Expression.raw(if (place)
                """["interpolate",["linear"],["zoom"],6,11.5,13,13.5,18,15.5]"""
            else """["interpolate",["linear"],["zoom"],11,10.5,15,12.5,18,14]""")
            layer.setProperties(
                textSize(size),
                textColor(c(if (dark) (if (place) 0xCBD3DF else 0xB2BCCB) else 0x233043)),
                textHaloColor(c(if (dark) 0x101620 else 0xF7F9FC)),
                textHaloWidth(if (place) 1.5f else 1.3f),
                textHaloBlur(0.65f),
            )
        }
    }

    /**
     * Puts back a value read from the style. One the style gave as an expression (a size that grows
     * with zoom, say) comes back as JSON, which the map only takes once turned into an expression again.
     */
    private fun restore(layer: Layer, v: PropertyValue<*>) {
        val value = v.value
        runCatching {
            when (value) {
                null -> layer.setProperties(PropertyValue<Any?>(v.name, null))
                is Number, is String, is Boolean, is Array<*> -> layer.setProperties(v)
                else -> {
                    val json = value.toString()
                    if (json.startsWith("[")) layer.setProperties(PropertyValue(v.name, org.maplibre.android.style.expressions.Expression.raw(json)))
                    else json.toFloatOrNull()?.let { layer.setProperties(PropertyValue(v.name, it)) }
                }
            }
        }
    }
}
