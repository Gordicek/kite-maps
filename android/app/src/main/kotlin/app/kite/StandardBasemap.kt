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
            put("show3dObjects", !indoor)
            put("show3dBuildings", !indoor && buildings)
            put("show3dTrees", !indoor && trees)
            put("show3dLandmarks", !indoor)
            put("showPlaceLabels", true)
            put("showRoadLabels", true)
            put("colorRoadLabels", when {
                !dark -> "#26303C"
                horizon -> "#DAD3C6"
                else -> "#C8CDD4"
            })
            put("colorPlaceLabels", when {
                !dark -> "#26303C"
                horizon -> "#E4DDD0"
                else -> "#D5D8DD"
            })
            if (!horizon) put("showHdRoads", true)
            for (field in MapColor.entries) {
                val key = field.styleKey ?: continue
                if (horizon && field != MapColor.LAND && field != MapColor.BUILDINGS &&
                    palette[field].equals(MapPalette.horizonNight[field], ignoreCase = true)) continue
                val painted = palette.mapboxColor(field, dark)
                val classic = palette == MapPalette.default(dark)
                put(key, painted)
                if (field == MapColor.HIGHWAYS) put("colorTrunks", if (classic) painted else
                    mixMapColor(palette.mapboxColor(MapColor.STREETS, dark), painted, 0.62))
                if (field == MapColor.STREETS && !classic) put("colorHdRoads", painted)
            }
        }

    fun lights(dark: Boolean, horizon: Boolean, shadows: Boolean): String? {
        if (horizon) {
            if (shadows) return null
            return """[{"id":"kite-ambient","type":"ambient","properties":{"color":"#B4BCE6","intensity":0.11}},{"id":"kite-sun","type":"directional","properties":{"color":"#D2DCFF","direction":[200,40],"intensity":0.06,"cast-shadows":false,"shadow-intensity":0.6}}]"""
        }
        val ambient = if (dark) 0.52 else 0.8
        val sunlight = if (dark) 0.42 else 0.35
        val ambientColor = if (dark) "#E8ECF4" else "#FFF5E6"
        val lightColor = if (dark) "#F2F5FA" else "#FFF5E6"
        val pitch = if (dark) 56 else 48
        return """[{"id":"kite-ambient","type":"ambient","properties":{"color":"$ambientColor","intensity":$ambient}},{"id":"kite-sun","type":"directional","properties":{"color":"$lightColor","direction":[210,$pitch],"intensity":$sunlight,"cast-shadows":$shadows,"shadow-intensity":0.32}}]"""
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
