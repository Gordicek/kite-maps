package app.kite

import com.mapbox.maps.Style
import org.json.JSONArray
import org.json.JSONObject

/** One palette for the main Mapbox renderer and its settings preview. */
internal object StandardBasemap {
    fun config(dark: Boolean, palette: MapPalette, buildings: Boolean, trees: Boolean, indoor: Boolean): Map<String, Any> =
        buildMap {
            val horizon = dark && palette.horizon
            put("lightPreset", if (dark) "night" else "day")
            put("showPointOfInterestLabels", false)
            put("showTransitLabels", false)
            put("show3dObjects", !indoor && (buildings || trees))
            put("show3dBuildings", !indoor && buildings)
            put("show3dTrees", !indoor && trees)
            put("show3dLandmarks", !indoor && buildings)
            put("showPlaceLabels", true)
            put("showRoadLabels", true)
            put("colorRoadLabels", when {
                !dark -> "#26303C"
                horizon -> "#B6B1A6"
                else -> "#A8B2C1"
            })
            put("colorPlaceLabels", when {
                !dark -> "#26303C"
                horizon -> "#C8C3B8"
                else -> "#C4CCD8"
            })
            put("showHdRoads", !dark)
            for (field in MapColor.entries) {
                val key = field.styleKey ?: continue
                if (horizon && field != MapColor.LAND && field != MapColor.BUILDINGS &&
                    palette[field].equals(MapPalette.horizonNight[field], ignoreCase = true)) continue
                val painted = palette.mapboxColor(field, dark)
                val classic = palette == MapPalette.default(dark)
                put(key, painted)
                if (field == MapColor.HIGHWAYS) put("colorTrunks", if (classic) painted else
                    mixMapColor(palette.mapboxColor(MapColor.STREETS, dark), painted, 0.62))
                if (field == MapColor.STREETS) put("colorHdRoads", painted)
            }
        }

    fun runtimeLights(dark: Boolean, horizon: Boolean, shadows: Boolean): String? =
        lights(dark, horizon, shadows) ?: if (dark) lights(dark = true, horizon = horizon, shadows = false) else null

    fun lights(dark: Boolean, horizon: Boolean, shadows: Boolean): String? {
        if (horizon) {
            if (shadows) return null
            return """[{"id":"kite-ambient","type":"ambient","properties":{"color":"#B4BCE6","intensity":0.11}},{"id":"kite-sun","type":"directional","properties":{"color":"#D2DCFF","direction":[200,40],"intensity":0.06,"cast-shadows":false,"shadow-intensity":0.6}}]"""
        }
        if (dark) {
            if (shadows) return null
            return """[{"id":"kite-ambient","type":"ambient","properties":{"color":"#E2E8F5","intensity":0.14}},{"id":"kite-sun","type":"directional","properties":{"color":"#EEF2FC","direction":[210,56],"intensity":0.08,"cast-shadows":false,"shadow-intensity":0.32}}]"""
        }
        return """[{"id":"kite-ambient","type":"ambient","properties":{"color":"#FFF5E6","intensity":0.8}},{"id":"kite-sun","type":"directional","properties":{"color":"#FFF5E6","direction":[210,48],"intensity":0.35,"cast-shadows":$shadows,"shadow-intensity":0.42}}]"""
    }

    fun json(dark: Boolean, palette: MapPalette, buildings: Boolean, trees: Boolean, indoor: Boolean, shadows: Boolean): String {
        val horizon = dark && palette.horizon
        val config = JSONObject(config(dark, palette, buildings, trees, indoor))
        if (horizon) {
            config.put("theme", "custom")
            config.put("theme-data", HorizonLut.BASE64)
        }
        return JSONObject()
            .put("version", 8).put("sources", JSONObject()).put("layers", JSONArray())
            .put("glyphs", "mapbox://fonts/mapbox/{fontstack}/{range}.pbf")
            .put("imports", JSONArray().put(JSONObject().put("id", "basemap").put("url", Style.STANDARD).put("config", config)))
            .apply { lights(dark, horizon, shadows)?.let { put("lights", JSONArray(it)) } }
            .toString()
    }
}
