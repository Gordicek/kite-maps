package app.kite

import android.app.Application
import app.kite.core.GoogleClient
import app.kite.core.KeyValue
import app.kite.core.RoadCache
import app.kite.core.WazeCameraStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Starts once per launch: hands the engine its storage before any screen asks for it. */
class KiteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        KeyValue.store = PrefsStore(getSharedPreferences("kite", MODE_PRIVATE))
        RoadCache.defaultFile = File(cacheDir, "roads.json")
        WazeCameraStore.defaultFile = File(cacheDir, "waze-cameras.json")
        org.maplibre.android.MapLibre.getInstance(this, AppSettings.activeMapboxToken,
            org.maplibre.android.WellKnownTileServer.Mapbox, org.maplibre.android.RenderingEngine.Type.OPENGL)
        CoroutineScope(Dispatchers.Main).launch { AssistantSettings.load() }
        // Warm disk caches & Google session in the background so first map pan/POI/ETA is instant.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            AmbientPlacesCache.preload(this@KiteApp)
            WazeHistory.preloadAsync()
            if (!AppSettings.noGoogle) {
                runCatching { GoogleClient.shared.prewarm() }
            }
        }
    }

    companion object {
        lateinit var app: KiteApp
            private set
    }
}
