package app.kite

import android.app.Application
import app.kite.core.GoogleClient
import app.kite.core.Http
import app.kite.core.KeyValue
import app.kite.core.ObehyMotisClient
import app.kite.core.RoadCache
import app.kite.core.TransitousClient
import app.kite.core.WazeCameraStore
import coil.ImageLoader
import coil.ImageLoaderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Starts once per launch: hands the engine its storage before any screen asks for it. */
class KiteApp : Application(), ImageLoaderFactory {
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

    /**
     * Coil's default OkHttp client says only "okhttp/4.x", and Wikimedia's thumbnail server
     * answers 403 to library user agents. Every image of the app loads with the app's own name.
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient {
            Http.plain.newBuilder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent()).build())
            }.build()
        }
        .crossfade(true)
        .build()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < TRIM_MEMORY_RUNNING_LOW) return
        // Parsed transit networks are the largest things the map keeps in memory; they reload on demand.
        TransitousClient.releaseMemory()
        ObehyMotisClient.releaseMemory()
        TransitStopsCache.trim()
    }

    companion object {
        lateinit var app: KiteApp
            private set

        fun userAgent(): String = "KiteMaps-Android/${BuildConfig.VERSION_NAME} (https://github.com/Gordicek/kite-maps)"
    }
}
