package app.kite

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import app.kite.core.LatLng
import app.kite.core.isWebMercatorCoordinate

/** A GPS fix as the app uses it. */
data class Fix(
    val lat: Double, val lng: Double,
    val accuracy: Double, val speed: Double, val course: Double, val altitude: Double, val timeMillis: Long,
    /**
     * When the fix was taken by the phone's own running timer (not its clock), for how old it is:
     * a clock a few seconds out showed "GPS lost" with GPS working.
     */
    val elapsedMs: Long = SystemClock.elapsedRealtime(),
) {
    /** How old the fix is, in milliseconds. */
    val ageMs get() = SystemClock.elapsedRealtime() - elapsedMs
    val coord get() = LatLng(lat, lng)
    /** Meters per second; negative when unknown. */
    val speedKnown get() = speed >= 0
    val courseKnown get() = course >= 0
}

/**
 * GPS for search bias and navigation, straight from the phone's GPS (no Google Play Services,
 * so it works on GrapheneOS). The map draws the dot from this too.
 */
object LocationService {
    var last by mutableStateOf<Fix?>(null); private set
    var authorized by mutableStateOf(false); private set
    var denied by mutableStateOf(false)
    /** The phone's own Location switch is off (Kite's permission can still be on). */
    var systemOff by mutableStateOf(false); private set
    var reducedAccuracy by mutableStateOf(false); private set
    var onUpdate: ((Fix) -> Unit)? = null

    private val lm by lazy { KiteApp.app.getSystemService(Context.LOCATION_SERVICE) as LocationManager }
    private var started = false
    private var navigating = false

    private val listener = LocationListener { loc -> handle(loc) }

    /** Test drives on the build's emulator: fixes come from a made-up drive, not the GPS. */
    var simulating = false

    fun inject(f: Fix) = publish(f)

    private var savedPositionAt = 0L

    internal fun mapStartPosition(): LatLng? =
        if (authorized) last?.coord ?: AppSettings.lastMapPosition.takeUnless { reducedAccuracy } else null

    private var countrySample: LatLng? = null
    private var countrySampleAt = 0L

    private fun updateUnits(at: LatLng) {
        val now = SystemClock.elapsedRealtime()
        if (now - countrySampleAt < 60_000 && countrySample?.distanceTo(at)?.let { it < 2000 } == true) return
        countrySampleAt = now
        countrySample = at
        // Use the visited network, not the SIM's home country. No remote GPS lookup.
        Fmt.detectedCountry = if (app.kite.core.CzechGeography.isInCzechia(at)) "CZ" else runCatching {
            KiteApp.app.getSystemService(android.telephony.TelephonyManager::class.java)
                ?.networkCountryIso.orEmpty().uppercase(java.util.Locale.ROOT)
        }.getOrDefault("")
    }

    private fun publish(fix: Fix) {
        if (!fix.coord.isWebMercatorCoordinate()) return
        if (!simulating && authorized && !reducedAccuracy && fix.accuracy in 0.0..200.0) {
            val saved = AppSettings.lastMapPosition
            val now = SystemClock.elapsedRealtime()
            if (saved == null || now - savedPositionAt >= 5_000 && saved.distanceTo(fix.coord) >= 15.0) {
                AppSettings.lastMapPosition = fix.coord
                savedPositionAt = now
            }
        }
        if (!simulating && authorized && AppSettings.units == UnitsMode.AUTO) updateUnits(fix.coord)
        last = fix
        onUpdate?.invoke(fix)
    }

    private fun handle(loc: Location) {
        if (simulating) return
        if (!loc.hasAccuracy() && loc.provider != LocationManager.GPS_PROVIDER) return
        val taken = takenAt(loc)
        if (SystemClock.elapsedRealtime() - taken !in 0..120_000L) return
        // A network fix is only taken while GPS hasn't given anything for a while.
        val prev = last
        if (prev != null && taken < prev.elapsedMs) return
        if (loc.provider != LocationManager.GPS_PROVIDER && prev != null && prev.accuracy < loc.accuracy &&
            taken - prev.elapsedMs < 10_000) return
        val f = Fix(
            loc.latitude, loc.longitude, loc.accuracy.toDouble(),
            if (loc.hasSpeed()) loc.speed.toDouble() else -1.0,
            // A bearing the phone itself rates as rough (45° or worse, e.g. between tall buildings) isn't
            // used, like the iPhone app: it can look like driving the wrong way.
            if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 0.5 &&
                (!loc.hasBearingAccuracy() || loc.bearingAccuracyDegrees < 45)) loc.bearing.toDouble() else -1.0,
            loc.altitude, loc.time, taken,
        )
        publish(f)
    }

    /** When [loc] was taken, by the phone's running timer; from its clock time only if the timer's is missing. */
    private fun takenAt(loc: Location): Long =
        if (loc.elapsedRealtimeNanos > 0) loc.elapsedRealtimeNanos / 1_000_000
        else SystemClock.elapsedRealtime() - (System.currentTimeMillis() - loc.time)

    fun refreshPermission() {
        val c = KiteApp.app
        val fine = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        authorized = fine || coarse
        reducedAccuracy = coarse && !fine
        watchSwitch()
        val wasOff = systemOff
        systemOff = !androidx.core.location.LocationManagerCompat.isLocationEnabled(lm)
        // Switched back on while Kite was away: ask every provider again, the network one too.
        if (wasOff && !systemOff && started) request(if (navigating) 0 else 1000)
        if (authorized) denied = false
        // Only while Kite is on screen or driving: the Location switch flipped with Kite in the
        // background mustn't turn GPS back on.
        if (authorized && (visible || navigating)) start()
    }

    /** Kite is on screen (set by the activity). */
    var visible = false

    private var watching = false

    /** The Location switch flipped from the quick settings while Kite stays open: notice it straight away. */
    private fun watchSwitch() {
        if (watching) return
        watching = true
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { refreshPermission() }
        }
        androidx.core.content.ContextCompat.registerReceiver(KiteApp.app, receiver,
            android.content.IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (!authorized) return
        if (started) return
        started = true
        request(if (navigating) 0 else 1000)
        val known = (liveProviders() + LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
        val best = known.maxByOrNull(::takenAt)
        if (!simulating && !reducedAccuracy && AppSettings.lastMapPosition == null) {
            // On upgrade, Android may already have a position from before the app stored its own.
            known.filter { it.hasAccuracy() && it.accuracy in 0f..200f }
                .maxByOrNull(::takenAt)?.let { LatLng(it.latitude, it.longitude) }
                ?.takeIf { it.isWebMercatorCoordinate() }?.let { AppSettings.lastMapPosition = it }
        }
        // At most 2 minutes old, like the iPhone: an older one is somewhere already left.
        val bestAt = best?.let { takenAt(it) }
        if (!simulating && best != null && bestAt != null && last == null &&
            SystemClock.elapsedRealtime() - bestAt in 0..120_000L) {
            publish(Fix(best.latitude, best.longitude, best.accuracy.toDouble(), -1.0, -1.0, best.altitude, best.time, bestAt))
        }
    }

    private fun liveProviders() = buildList {
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (!navigating && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && LocationManager.FUSED_PROVIDER in lm.allProviders) {
            add(LocationManager.FUSED_PROVIDER)
        }
    }

    @SuppressLint("MissingPermission")
    private fun request(intervalMs: Long) {
        runCatching { lm.removeUpdates(listener) }
        for (p in liveProviders()) {
            if (runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) || p == LocationManager.GPS_PROVIDER) {
                runCatching { lm.requestLocationUpdates(p, intervalMs, 0f, listener, Looper.getMainLooper()) }
            }
        }
    }

    private var lastGuidanceRequestAt = -10_000L
    private var guidanceFixRequest: CancellationSignal? = null

    /** Ask directly for GPS in addition to restoring the continuous listener. */
    @SuppressLint("MissingPermission")
    fun requestGuidanceFix() {
        if (!authorized || systemOff || simulating) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastGuidanceRequestAt < 2_000L) return
        lastGuidanceRequestAt = now
        if (!started) start()
        if (!navigating) request(0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            guidanceFixRequest?.cancel()
            val signal = CancellationSignal()
            guidanceFixRequest = signal
            runCatching {
                lm.getCurrentLocation(LocationManager.GPS_PROVIDER, signal, KiteApp.app.mainExecutor) { loc ->
                    if (guidanceFixRequest === signal) {
                        guidanceFixRequest = null
                        loc?.let(::handle)
                    }
                }
            }.onFailure { guidanceFixRequest = null }
        }
    }

    /** Full-rate GPS for a drive (the drive service keeps it running with the screen off). */
    fun setNavigating(on: Boolean) {
        navigating = on
        if (started) request(if (on) 0 else 1000)
    }

    fun stop() {
        if (navigating) return
        guidanceFixRequest?.cancel()
        guidanceFixRequest = null
        started = false
        runCatching { lm.removeUpdates(listener) }
        // Back later, perhaps somewhere else: the last fix isn't where the phone is any more.
        last = null
    }

    /** Kite's page in the phone's Settings, where location can be turned back on. */
    fun openSettings(c: Context) {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Whether the phone has an internet connection, so a failed search or route can say why. */
object Connectivity {
    var online by mutableStateOf(true); private set
    private var started = false

    fun start(c: Context) {
        if (started) return
        started = true
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        online = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { post(true) }
            // Wi-Fi to mobile data can report the old network lost after the new one is up.
            override fun onLost(network: Network) {
                post(cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
            }
        })
    }

    private fun post(v: Boolean) = android.os.Handler(Looper.getMainLooper()).post { online = v }

    /** "No internet connection." when offline, else [fallback]. */
    fun explain(fallback: String) = if (online) fallback else "No internet connection. Check your signal and try again."
}
