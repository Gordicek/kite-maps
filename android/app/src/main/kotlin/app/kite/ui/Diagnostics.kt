@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Floating 1-tap debug capture pill (when enabled in Diagnostics) so testers can snapshot
 * frame metrics, UI/M3 trace events, logcat and settings from any screen.
 */
@Composable
fun DebugCaptureHud(model: AppModel, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var capturing by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(KiteDebugRecorder.frameStats()) }
    var count by remember { mutableIntStateOf(KiteDebugRecorder.eventCount()) }

    LaunchedEffect(Unit) {
        while (true) {
            stats = KiteDebugRecorder.frameStats()
            count = KiteDebugRecorder.eventCount()
            delay(1_000L)
        }
    }

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = interfaceSheet.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.45f)),
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier
                .clickable(enabled = !capturing) {
                    capturing = true
                    KiteDebugRecorder.record("DEBUG", "hud_quick_capture", "tab=${model.tab.name}")
                    scope.launch {
                        val zip = KiteDebugRecorder.writeDiagnosticZip(ctx, model)
                        capturing = false
                        if (zip != null) shareFile(ctx, zip)
                        else Toast.makeText(ctx, kt("Capture failed", "Zachycení selhalo"), Toast.LENGTH_SHORT).show()
                    }
                }
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.BugReport,
                contentDescription = kt("Capture debug bundle", "Zachytit debug balíček"),
                tint = interfaceAccentText,
                modifier = Modifier.size(16.dp),
            )
            Text(
                if (capturing) kt("Saving…", "Ukládám…")
                else String.format(Locale.ROOT, "P95 %.0fms · %d ev", stats.p95Ms, count),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = primaryText,
            )
        }
    }
}

/** One-tap helper invoked from the M3 Settings top bar or Diagnostics page. */
suspend fun quickCaptureAndShareDebug(ctx: Context, model: AppModel, includeMap: Boolean = false): Boolean {
    KiteDebugRecorder.record("DEBUG", "quick_capture_triggered", "tab=${model.tab.name}, screen=${model.settingsScreenName}")
    val mapPng = if (includeMap) mapPicture(model) else null
    val zip = KiteDebugRecorder.writeDiagnosticZip(ctx, model, mapPng = mapPng)
    return if (zip != null) {
        shareFile(ctx, zip)
        true
    } else false
}

/**
 * "Share diagnostics": records UI/M3/Map events, frame-time jank metrics, own-PID logcat,
 * crash reports, and live service probes into a portable ZIP you can send right from your phone.
 */
@Composable
fun DiagnosticsSettings(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = AppSettings
    var includeMap by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var quickSaving by remember { mutableStateOf(false) }
    val readyText = kt("Ready", "Připraveno")
    var status by remember { mutableStateOf(readyText) }
    var report by remember { mutableStateOf<File?>(null) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            tick++
            delay(1_500L)
        }
    }
    val stats = remember(tick) { KiteDebugRecorder.frameStats() }
    val mem = remember(tick) { KiteDebugRecorder.memorySummary() }
    val recent = remember(tick) { KiteDebugRecorder.recentEvents(12).asReversed() }
    val hasCrash = remember(tick) { KiteDebugRecorder.lastCrashReport(ctx) != null }

    SettingsGroup(
        header = kt("Test build flight recorder", "Záznamník testovací verze"),
        footer = kt(
            "Captures Material 3 UI transitions, Settings/Saved/Offline actions, map engine switches, frame-time jank (P50/P95/P99), own-app logcat and crashes. Nothing leaves your phone until you tap Share.",
            "Zaznamenává přechody Material 3 UI, akce v Nastavení/Uložených/Offline mapách, přepínání mapového enginu, plynulost snímků (P50/P95/P99), logcat aplikace a pády. Nic se neodesílá bez tvého sdílení.",
        ),
    ) {
        ToggleRow(
            kt("Record debug trace & frame metrics", "Zaznamenávat události a plynulost snímků"),
            Icons.Filled.BugReport,
            0x7C3AED,
            s.debugCaptureEnabled,
            detail = kt("Lightweight ring buffer (400 events) + background frame-time stats.", "Lehký kruhový buffer (400 událostí) + měření snímků na pozadí."),
        ) { s.debugCaptureEnabled = it }
        RowDivider()
        ToggleRow(
            kt("Debug shortcut in settings", "Tlačítko diagnostiky v nastavení"),
            Icons.Filled.BugReport, 0x7C3AED, s.showQuickDebug,
        ) { s.showQuickDebug = it }
        RowDivider()
        ToggleRow(
            kt("Floating quick-capture pill", "Plovoucí tlačítko rychlého zachycení"),
            Icons.Filled.Speed,
            0x2563EB,
            s.debugHudOverlay,
            detail = kt("Shows a tiny P95 ms pill on every screen to export a debug ZIP in 1 tap.", "Zobrazí malý štítek P95 ms na každé obrazovce pro 1-klik export ZIP."),
        ) { s.debugHudOverlay = it }
        RowDivider()
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                String.format(
                    Locale.ROOT,
                    "P50 %.1fms · P95 %.1fms · P99 %.1fms · Jank %.1f%% (%d/%d)",
                    stats.p50Ms, stats.p95Ms, stats.p99Ms, stats.jankPercent, stats.jankFrames, stats.totalFrames,
                ),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = primaryText,
            )
            Text(
                "$mem · ${KiteDebugRecorder.eventCount()} ${kt("events", "událostí")}" +
                    if (hasCrash) " · ${kt("Crash log saved", "Uložen záznam pádu")}" else "",
                fontSize = 12.sp,
                color = secondaryText,
            )
        }
        RowDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).tap {
                if (quickSaving) return@tap
                quickSaving = true
                scope.launch {
                    val ok = quickCaptureAndShareDebug(ctx, model, includeMap)
                    quickSaving = false
                    if (!ok) Toast.makeText(ctx, kt("Couldn't create debug bundle.", "Nepodařilo se vytvořit balíček."), Toast.LENGTH_SHORT).show()
                }
            }.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingLabel(
                if (quickSaving) kt("Building debug ZIP…", "Vytvářím debug ZIP…") else kt("Quick capture & share ZIP", "Rychle zachytit a sdílet ZIP"),
                Icons.Filled.Share,
                0x16A34A,
                Modifier.weight(1f),
                detail = kt("Instant trace + frame metrics + logcat + safe settings JSON", "Okamžitý záznam + snímky + logcat + nastavení bez tokenů"),
            )
        }
        RowDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).tap {
                KiteDebugRecorder.clear()
                tick++
                Toast.makeText(ctx, kt("Debug buffer cleared", "Debug záznam vymazán"), Toast.LENGTH_SHORT).show()
            }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingLabel(
                kt("Clear recorded events & frame stats", "Vymazat zaznamenané události a statistiky"),
                Icons.Filled.DeleteSweep,
                0x64748B,
                Modifier.weight(1f),
            )
        }
    }

    SettingsGroup(
        header = kt("Full diagnostics & service tests", "Plná diagnostika a testy služeb"),
        footer = kt(
            "Checks that Waze, OpenStreetMap and Oběhy.cz answer, and packs everything with your Kite version, phone model, trace and logcat into one ZIP file.",
            "Ověří dostupnost služeb Waze, OpenStreetMap a Oběhy.cz a zabalí výsledek spolu se záznamem událostí a logcatem do jednoho ZIP souboru.",
        ),
    ) {
        ToggleRow(
            kt("Include a picture of the map", "Přiložit snímek mapy"),
            Icons.Filled.Image,
            0x2563EB,
            includeMap,
            detail = kt("Attaches a screenshot of the visible map area.", "Připojí aktuální náhled mapy do diagnostického balíčku."),
        ) { includeMap = it }
        RowDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).tap {
                if (running) return@tap
                running = true; report = null; status = kt("Testing…", "Testování…")
                scope.launch {
                    report = runDiagnostics(ctx, model, includeMap) { status = it }
                    status = if (report != null) kt("Ready to share.", "Připraveno ke sdílení.")
                    else kt("Couldn't make the file.", "Nepodařilo se vytvořit soubor.")
                    running = false
                }
            }.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingLabel(
                if (running) kt("Testing…", "Testování…") else kt("Run service tests & build ZIP", "Spustit testy služeb a vytvořit ZIP"),
                Icons.Filled.PlayArrow,
                0x0F766E,
                Modifier.weight(1f),
                detail = status,
            )
        }
        report?.let { file ->
            RowDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { shareFile(ctx, file) }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingLabel(kt("Share diagnostics ZIP", "Sdílet diagnostický ZIP"), Icons.Filled.Share, 0x64748B, Modifier.weight(1f))
            }
        }
    }

    if (recent.isNotEmpty()) {
        SettingsGroup(header = kt("Recent captured events", "Poslední zachycené události")) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                recent.forEach { ev ->
                    Text(
                        KiteDebugRecorder.formatEvent(ev),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        color = secondaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (AppSettings.wazeOn) WazeConnectionStatus()
}

private suspend fun runDiagnostics(ctx: Context, model: AppModel, includeMap: Boolean, progress: (String) -> Unit): File? {
    val s = AppSettings
    val map = if (includeMap) mapPicture(model) else null
    val lines = mutableListOf(
        "Location allowed: ${LocationService.authorized}, precise: ${!model.location.reducedAccuracy}",
        "GPS accuracy now: ${model.location.last?.let { "${it.accuracy.toInt()} m" } ?: "no fix"}",
        "Road alerts: ${s.wazeOn}, on map: ${s.wazeOnMap}, heat map: ${s.wazeHeatmap}, no Google: ${s.noGoogle}",
        "Speed cameras: ${s.speedCameras}, plate cameras: ${s.plateCameras}, surveillance: ${s.surveillanceCameras}",
        "Live cameras: ${s.liveCams} (road ${s.liveRoadCams}, webcams ${s.liveWebcams}, route ${s.liveCamsOnRoute}), list: ${LiveCamStore.status ?: "not loaded"}",
        "Last Android crash: ${withContext(Dispatchers.IO) { lastAndroidCrash(ctx) } ?: "none"}",
        "Map picture included: ${map != null}",
    )
    suspend fun <T> timed(name: String, work: suspend () -> T?, describe: (T) -> String) {
        progress(kt("Testing $name…", "Testování: $name…"))
        val t0 = System.nanoTime()
        val result = runCatching { work() }.getOrNull()
        val ms = (System.nanoTime() - t0) / 1_000_000
        val line = "$name: " + (result?.let(describe) ?: "FAILED") + ", $ms ms"
        lines += line
        KiteDebugRecorder.record("DIAG", name, result?.let(describe) ?: "FAILED", ms)
    }
    timed("Waze live map", { Waze.alerts(51.49, -0.15, 51.53, -0.08) }) { "${it.size} reports" }
    timed("Speed cameras (OpenStreetMap)", { Overpass.cameras(51.49, -0.15, 51.53, -0.08, speed = true, plate = true) }) { "${it.size} cameras" }
    timed("Oběhy.cz public status", { ObehyApi.Passenger.status() }) { status ->
        val freshness = status["realtime"].asMaps().orEmpty().joinToString { "${it["source"]}: ${it["last_seen"]}" }
        "API ${status["api_version"]}, release ${status["release_id"]}, feeds: $freshness"
    }
    return KiteDebugRecorder.writeDiagnosticZip(ctx, model, serviceLines = lines, mapPng = map)
}

private fun lastAndroidCrash(context: Context): String? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    return runCatching {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return@runCatching null
        val exit = manager.getHistoricalProcessExitReasons(context.packageName, 0, 20).firstOrNull {
            it.reason == ApplicationExitInfo.REASON_CRASH || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
        } ?: return@runCatching null
        val kind = if (exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) "native" else "managed"
        "$kind, status ${exit.status}, ${Instant.ofEpochMilli(exit.timestamp)}"
    }.getOrNull()
}

/** A PNG of the map as it is on screen, or null if it can't be had within a few seconds. */
private suspend fun mapPicture(model: AppModel): ByteArray? {
    val m = model.map ?: return null
    val bmp = withTimeoutOrNull(5000) { suspendCancellableCoroutine<Bitmap?> { cont -> m.snapshot { if (cont.isActive) cont.resume(it) } } } ?: return null
    return withContext(Dispatchers.Default) { ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
}

private fun shareFile(ctx: Context, file: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, kt("Share diagnostics", "Sdílet diagnostiku")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
