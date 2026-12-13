package app.kite

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * Lightweight in-app flight recorder for test builds:
 * - Bounded ring buffer of UI / Material 3 / Map / Performance events
 * - Background FrameMetrics jank & P50/P95/P99 frame-time tracker (zero main-thread cost)
 * - Uncaught crash persister (writes last_crash.txt + recent events)
 * - Own-PID logcat tail + redacted settings snapshot + 1-tap ZIP bundle
 */
object KiteDebugRecorder {
    private const val TAG = "KiteDebug"
    private const val MAX_EVENTS = 400
    private const val MAX_FRAME_SAMPLES = 360

    data class Event(
        val atMs: Long,
        val category: String,
        val name: String,
        val detail: String = "",
        val durationMs: Long? = null,
    )

    data class FrameStats(
        val totalFrames: Long = 0L,
        val jankFrames: Long = 0L,
        val slowFrames: Long = 0L,
        val frozenFrames: Long = 0L,
        val p50Ms: Double = 0.0,
        val p95Ms: Double = 0.0,
        val p99Ms: Double = 0.0,
        val maxMs: Double = 0.0,
    ) {
        val jankPercent: Double
            get() = if (totalFrames <= 0L) 0.0 else (jankFrames * 100.0) / totalFrames
    }

    private val lock = Any()
    private val events = ArrayDeque<Event>(MAX_EVENTS)
    private val frameSamplesMs = FloatArray(MAX_FRAME_SAMPLES)
    private var frameSampleCursor = 0
    private var frameSampleCount = 0
    private var totalFrames = 0L
    private var jankFrames = 0L
    private var slowFrames = 0L
    private var frozenFrames = 0L
    private var maxFrameMs = 0f

    @Volatile
    private var crashHandlerInstalled = false

    private var metricsThread: HandlerThread? = null
    private var metricsHandler: Handler? = null
    private var attachedWindow: Window? = null
    private var frameListener: Window.OnFrameMetricsAvailableListener? = null

    private val timeFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT).withZone(ZoneId.systemDefault())
    private val fileFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT).withZone(ZoneId.systemDefault())

    fun record(category: String, name: String, detail: String = "", durationMs: Long? = null) {
        val enabled = runCatching { AppSettings.debugCaptureEnabled }.getOrDefault(true)
        if (!enabled) return
        val ev = Event(System.currentTimeMillis(), category, name, detail, durationMs)
        synchronized(lock) {
            if (events.size >= MAX_EVENTS) events.removeFirst()
            events.addLast(ev)
        }
        val dur = durationMs?.let { " (${it}ms)" }.orEmpty()
        val det = if (detail.isNotBlank()) " · $detail" else ""
        runCatching { Log.d(TAG, "[$category] $name$det$dur") }
    }

    fun recordError(category: String, name: String, error: Throwable) {
        record(category, name, "${error.javaClass.simpleName}: ${error.message.orEmpty().take(160)}")
    }

    fun recentEvents(limit: Int = MAX_EVENTS): List<Event> = synchronized(lock) {
        val count = limit.coerceAtMost(events.size)
        if (count <= 0) emptyList() else events.toList().takeLast(count)
    }

    fun eventCount(): Int = synchronized(lock) { events.size }

    fun clear() {
        synchronized(lock) {
            events.clear()
            frameSampleCursor = 0
            frameSampleCount = 0
            totalFrames = 0L
            jankFrames = 0L
            slowFrames = 0L
            frozenFrames = 0L
            maxFrameMs = 0f
        }
        record("DEBUG", "buffer_cleared")
    }

    fun frameStats(): FrameStats = synchronized(lock) {
        if (frameSampleCount == 0) {
            return FrameStats(totalFrames, jankFrames, slowFrames, frozenFrames, 0.0, 0.0, 0.0, maxFrameMs.toDouble())
        }
        val copy = FloatArray(frameSampleCount)
        System.arraycopy(frameSamplesMs, 0, copy, 0, frameSampleCount)
        copy.sort()
        fun pct(p: Double): Double {
            val idx = ((copy.size - 1) * p).roundToInt().coerceIn(0, copy.lastIndex)
            return copy[idx].toDouble()
        }
        FrameStats(
            totalFrames = totalFrames,
            jankFrames = jankFrames,
            slowFrames = slowFrames,
            frozenFrames = frozenFrames,
            p50Ms = pct(0.50),
            p95Ms = pct(0.95),
            p99Ms = pct(0.99),
            maxMs = maxFrameMs.toDouble(),
        )
    }

    fun attachWindow(window: Window) {
        if (attachedWindow === window) return
        detachWindow()
        val thread = HandlerThread("kite-frame-metrics", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        val handler = Handler(thread.looper)
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (!runCatching { AppSettings.debugCaptureEnabled }.getOrDefault(true)) return@OnFrameMetricsAvailableListener
            val totalNs = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if (totalNs <= 0L) return@OnFrameMetricsAvailableListener
            val ms = totalNs / 1_000_000f
            synchronized(lock) {
                totalFrames++
                if (ms > 16.67f) jankFrames++
                if (ms > 33.33f) slowFrames++
                if (ms > 700f) frozenFrames++
                if (ms > maxFrameMs) maxFrameMs = ms
                frameSamplesMs[frameSampleCursor] = ms
                frameSampleCursor = (frameSampleCursor + 1) % MAX_FRAME_SAMPLES
                if (frameSampleCount < MAX_FRAME_SAMPLES) frameSampleCount++
            }
            if (ms >= 80f) {
                record("PERF", "frame_spike", String.format(Locale.ROOT, "%.1f ms", ms), ms.toLong())
            }
        }
        runCatching {
            window.addOnFrameMetricsAvailableListener(listener, handler)
            metricsThread = thread
            metricsHandler = handler
            attachedWindow = window
            frameListener = listener
        }.onFailure {
            thread.quitSafely()
        }
    }

    fun detachWindow() {
        val w = attachedWindow
        val l = frameListener
        attachedWindow = null
        frameListener = null
        if (w != null && l != null) {
            runCatching { w.removeOnFrameMetricsAvailableListener(l) }
        }
        metricsThread?.quitSafely()
        metricsThread = null
        metricsHandler = null
    }

    fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val out = buildString {
                    appendLine("Crash UTC: ${Instant.now()}")
                    appendLine("Thread: ${thread.name}")
                    appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    appendLine()
                    appendLine(sw.toString())
                    appendLine("--- Recent Events ---")
                    recentEvents(60).forEach { ev ->
                        appendLine(formatEvent(ev))
                    }
                }
                File(appContext.filesDir, "last_crash.txt").writeText(out)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun lastCrashReport(context: Context): String? = runCatching {
        val f = File(context.filesDir, "last_crash.txt")
        if (f.exists() && f.length() > 0L) f.readText() else null
    }.getOrNull()

    fun formatEvent(ev: Event): String {
        val ts = timeFmt.format(Instant.ofEpochMilli(ev.atMs))
        val dur = ev.durationMs?.let { " [${it}ms]" }.orEmpty()
        val det = if (ev.detail.isNotBlank()) " — ${ev.detail}" else ""
        return "$ts [${ev.category}] ${ev.name}$det$dur"
    }

    fun memorySummary(): String {
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0)
        val maxMb = rt.maxMemory() / (1024.0 * 1024.0)
        val nativeMb = Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
        return String.format(Locale.ROOT, "JVM %.1f / %.0f MB · Native %.1f MB", usedMb, maxMb, nativeMb)
    }

    private fun readOwnLogcat(maxLines: Int = 800): String {
        return runCatching {
            val pid = Process.myPid().toString()
            val proc = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=$pid", "-t", maxLines.toString())
                .redirectErrorStream(true)
                .start()
            val text = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor(3, TimeUnit.SECONDS)
            text.ifBlank { "(empty logcat for pid $pid)" }
        }.getOrElse { "logcat unavailable: ${it.message}" }
    }

    private fun redactedSettingsJson(): String = runCatching {
        val raw = AppSettings.exportAllPreferences()
        val obj = JSONObject()
        val secretHints = listOf("token", "key", "secret", "password", "auth")
        for ((k, v) in raw) {
            val sensitive = secretHints.any { k.contains(it, ignoreCase = true) }
            obj.put(k, if (sensitive) "<redacted>" else v.toString())
        }
        obj.toString(2)
    }.getOrElse { "{}" }

    private fun exitReasonsSummary(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "API < 30"
        return runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return@runCatching "unavailable"
            val list = am.getHistoricalProcessExitReasons(context.packageName, 0, 8)
            if (list.isEmpty()) "none"
            else list.joinToString("\n") { info ->
                val reason = when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "CRASH"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                    else -> "REASON_${info.reason}"
                }
                "  ${Instant.ofEpochMilli(info.timestamp)} · $reason (status=${info.status}, desc=${info.description.orEmpty()})"
            }
        }.getOrElse { "error: ${it.message}" }
    }

    suspend fun writeDiagnosticZip(
        context: Context,
        model: AppModel,
        serviceLines: List<String> = emptyList(),
        mapPng: ByteArray? = null,
    ): File? = withContext(Dispatchers.IO) {
        runCatching {
            val now = Instant.now()
            val stats = frameStats()
            val s = AppSettings
            val summary = buildString {
                appendLine("=== Kite Driving Test & Debug Snapshot ===")
                appendLine("Created (UTC): $now")
                appendLine("Version: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
                appendLine("Package: ${context.packageName}")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Memory: ${memorySummary()}")
                appendLine()
                appendLine("--- UI & Mode ---")
                appendLine("Interface palette: ${s.interfacePalette.name} (${s.interfacePalette.displayName})")
                appendLine("Theme: ${s.theme.name} · AMOLED: ${s.amoledDark} · Reduced motion: ${s.reducedMotion}")
                appendLine("Settings icon colors: ${s.settingsIconColors.name} · Simple mode: ${s.simpleMode}")
                appendLine("Active tab: ${model.tab.name} · Settings screen: ${model.settingsScreenName}")
                appendLine("Map engine: ${if (s.standardMap && s.activeMapboxToken != null) "Mapbox Standard" else "MapLibre"} · FrameRate: ${s.mapFrameRate.name}")
                appendLine("Navigating: ${model.nav != null} · Transit guiding: ${model.transitGuidance != null}")
                appendLine()
                appendLine("--- Frame & Jank Metrics ---")
                appendLine(
                    String.format(
                        Locale.ROOT,
                        "Frames: %d · Jank(>16.7ms): %d (%.1f%%) · Slow(>33.3ms): %d · Frozen(>700ms): %d",
                        stats.totalFrames, stats.jankFrames, stats.jankPercent, stats.slowFrames, stats.frozenFrames,
                    ),
                )
                appendLine(
                    String.format(
                        Locale.ROOT,
                        "Frame time P50=%.1fms · P95=%.1fms · P99=%.1fms · Max=%.1fms",
                        stats.p50Ms, stats.p95Ms, stats.p99Ms, stats.maxMs,
                    ),
                )
                appendLine()
                appendLine("--- Historical Process Exit Reasons ---")
                appendLine(exitReasonsSummary(context))
                if (serviceLines.isNotEmpty()) {
                    appendLine()
                    appendLine("--- Service & Connectivity Checks ---")
                    serviceLines.forEach { appendLine(it) }
                }
            }

            val traceText = recentEvents(MAX_EVENTS).joinToString("\n", transform = ::formatEvent)
                .ifBlank { "(no events recorded yet)" }
            val logcatText = readOwnLogcat(900)
            val settingsJson = redactedSettingsJson()
            val lastCrash = lastCrashReport(context)

            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            val stamp = fileFmt.format(now)
            val file = File(dir, "Kite-debug-$stamp.zip")
            ZipOutputStream(file.outputStream()).use { zip ->
                fun put(name: String, bytes: ByteArray) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                put("summary.txt", summary.toByteArray(Charsets.UTF_8))
                put("events-trace.txt", traceText.toByteArray(Charsets.UTF_8))
                put("logcat.txt", logcatText.toByteArray(Charsets.UTF_8))
                put("settings-safe.json", settingsJson.toByteArray(Charsets.UTF_8))
                if (lastCrash != null) put("last-crash.txt", lastCrash.toByteArray(Charsets.UTF_8))
                if (mapPng != null) put("map.png", mapPng)
            }
            record("DEBUG", "bundle_written", "${file.name} (${file.length() / 1024} KB)")
            file
        }.getOrNull()
    }
}
