package app.kite

import androidx.compose.runtime.snapshots.Snapshot

internal enum class MapLayer(val setting: kotlin.reflect.KMutableProperty0<Boolean>) {
    TRAFFIC(AppSettings::mapTraffic), REPORTS(AppSettings::wazeOnMap),
    SPEED_CAMERAS(AppSettings::mapSpeedCameras), PLATE_CAMERAS(AppSettings::mapPlateCameras),
    SURVEILLANCE(AppSettings::surveillanceCameras), LIVE_CAMERAS(AppSettings::mapLiveCameras),
    POLICE_HEAT(AppSettings::wazeHeatmap), HIKING(AppSettings::hikingTrails),
    CYCLING(AppSettings::bikeTrails), TRANSIT(AppSettings::transitLines),
    FOOTPATHS(AppSettings::footpaths), CYCLEWAYS(AppSettings::cycleways),
    RADAR(AppSettings::rainRadar), BUILDINGS(AppSettings::mapBuildings), TERRAIN_3D(AppSettings::terrain3D),
    HILLSHADE(AppSettings::terrain), TREES(AppSettings::mapTrees), LAMPS(AppSettings::streetLamps),
    GOOGLE_PLACES(AppSettings::googleMapPlaces), OSM_PLACES(AppSettings::openMapPlaces),
    STREET_VIEW(AppSettings::streetViewCoverage), HORIZON_PEAKS(AppSettings::horizonPeaksLayer),
    LIVE_VEHICLES(AppSettings::liveTransitVehicles);

    private val bit get() = 1 shl ordinal
    var shown: Boolean
        get() = setting.get()
        set(value) { setting.set(value) }

    companion object {
        fun mask(layers: Iterable<MapLayer>): Int = layers.fold(0) { mask, layer -> mask or layer.bit }
        fun visibleMask(): Int = mask(entries.filter { it.shown })
        fun apply(mask: Int) = entries.forEach { layer ->
            val shown = (mask and layer.bit) != 0 || (layer == TRANSIT && mask and LIVE_VEHICLES.bit != 0)
            if (layer.shown != shown) layer.shown = shown
        }
    }
}

internal enum class LayerPreset(vararg layers: MapLayer) {
    CUSTOM,
    DRIVE(MapLayer.TRAFFIC, MapLayer.REPORTS, MapLayer.SPEED_CAMERAS, MapLayer.BUILDINGS),
    CITY(MapLayer.TRANSIT, MapLayer.FOOTPATHS, MapLayer.GOOGLE_PLACES, MapLayer.OSM_PLACES, MapLayer.BUILDINGS, MapLayer.TREES),
    HIKE(MapLayer.HIKING, MapLayer.TERRAIN_3D, MapLayer.HILLSHADE, MapLayer.RADAR, MapLayer.HORIZON_PEAKS),
    BIKE(MapLayer.CYCLING, MapLayer.CYCLEWAYS, MapLayer.HILLSHADE),
    WALK(MapLayer.FOOTPATHS, MapLayer.GOOGLE_PLACES, MapLayer.OSM_PLACES, MapLayer.BUILDINGS, MapLayer.TREES);

    val mask = MapLayer.mask(layers.asIterable())

    fun maskWith(overrides: Map<String, Int>): Int = overrides[name] ?: mask

    companion object {
        fun current(mask: Int): LayerPreset {
            val active = entries.getOrElse(AppSettings.activeLayerPreset) { CUSTOM }
            return active.takeIf { it.maskWith(AppSettings.savedLayerPresets) == mask } ?: CUSTOM
        }

        fun choose(preset: LayerPreset) {
            val before = MapLayer.visibleMask()
            val selected = current(before)
            if (selected == preset) return
            Snapshot.withMutableSnapshot {
                if (selected == CUSTOM) AppSettings.customMapLayers = before
                val next = if (preset == CUSTOM) AppSettings.customMapLayers.takeIf { it >= 0 } ?: before
                    else preset.maskWith(AppSettings.savedLayerPresets)
                MapLayer.apply(next)
                AppSettings.activeLayerPreset = preset.ordinal
            }
        }

        fun save(preset: LayerPreset, mask: Int) {
            if (preset == CUSTOM) {
                AppSettings.customMapLayers = mask
            } else {
                AppSettings.savedLayerPresets = AppSettings.savedLayerPresets + (preset.name to mask)
            }
            AppSettings.activeLayerPreset = preset.ordinal
        }

        fun reset(preset: LayerPreset) {
            if (preset == CUSTOM) return
            Snapshot.withMutableSnapshot {
                AppSettings.savedLayerPresets = AppSettings.savedLayerPresets - preset.name
                MapLayer.apply(preset.mask)
                AppSettings.activeLayerPreset = preset.ordinal
            }
        }

        fun set(layer: MapLayer, shown: Boolean, editing: LayerPreset? = null) {
            if (layer.shown == shown && !(layer == MapLayer.POLICE_HEAT && shown && !AppSettings.wazeOn)) return
            Snapshot.withMutableSnapshot {
                if (layer == MapLayer.TRANSIT && !shown) MapLayer.LIVE_VEHICLES.shown = false
                if (layer == MapLayer.LIVE_VEHICLES && shown) MapLayer.TRANSIT.shown = true
                if (layer == MapLayer.POLICE_HEAT && shown) AppSettings.waze = true
                layer.shown = shown
                save(editing ?: CUSTOM, MapLayer.visibleMask())
            }
        }
    }
}
