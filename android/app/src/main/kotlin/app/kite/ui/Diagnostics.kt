@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume

/**
 * "Share diagnostics": checks that the services Kite leans on answer, and packs the results
 * (plus, if you choose, a picture of the map) into a ZIP you can send with a bug report.
 */
@Composable
fun DiagnosticsSettings(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeMap by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    val readyText = kt("Ready", "Připraveno")
    var status by remember { mutableStateOf(readyText) }
    var report by remember { mutableStateOf<File?>(null) }

    SettingsGroup(
        header = kt("Diagnostics", "Diagnostika"),
        footer = kt(
            "Checks that Waze and OpenStreetMap answer, and puts that with your Kite version, phone model and settings into a small file to send with a bug report. Nothing is sent until you share it. The map picture can show where you are, so leave it off unless it helps.",
            "Ověří dostupnost služeb Waze a OpenStreetMap a zabalí výsledek spolu s verzí aplikace, modelem telefonu a nastavením do malého ZIP souboru. Nic se neodesílá bez tvého potvrzení. Snímek mapy může ukázat tvoji polohu.",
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
                if (running) kt("Testing…", "Testování…") else kt("Run tests", "Spustit testy"),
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
                SettingLabel(kt("Share diagnostics", "Sdílet diagnostiku"), Icons.Filled.Share, 0x64748B, Modifier.weight(1f))
            }
        }
    }
    if (AppSettings.wazeOn) WazeConnectionStatus()
}

private suspend fun runDiagnostics(ctx: Context, model: AppModel, includeMap: Boolean, progress: (String) -> Unit): File? {
    val s = AppSettings
    val map = if (includeMap) mapPicture(model) else null
    val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
    val lines = mutableListOf(
        "Kite diagnostics",
        "Created (UTC): ${Instant.now()}",
        "Kite: ${version?.versionName ?: "?"} (${version?.longVersionCode ?: "?"})",
        "App ID: ${ctx.packageName}",
        "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}",
        "Location allowed: ${LocationService.authorized}, precise: ${!model.location.reducedAccuracy}",
        "GPS accuracy now: ${model.location.last?.let { "${it.accuracy.toInt()} m" } ?: "no fix"}",
        "Road alerts: ${s.wazeOn}, on map: ${s.wazeOnMap}, heat map: ${s.wazeHeatmap}, no Google: ${s.noGoogle}",
        "Speed cameras: ${s.speedCameras}, plate cameras: ${s.plateCameras}, surveillance: ${s.surveillanceCameras}",
        "Live cameras: ${s.liveCams} (road ${s.liveRoadCams}, webcams ${s.liveWebcams}, route ${s.liveCamsOnRoute}), list: ${LiveCamStore.status ?: "not loaded"}",
        "Navigating: ${model.nav != null}",
        "Last Android crash: ${withContext(Dispatchers.IO) { lastAndroidCrash(ctx) } ?: "unavailable"}",
        "Map picture included: ${map != null} (it can show where you are).",
        "No GPS position, searches, saved places or accounts are in this file.",
        "",
        "Service tests (fixed box in central London):",
    )
    suspend fun <T> timed(name: String, work: suspend () -> T?, describe: (T) -> String) {
        progress(kt("Testing $name…", "Testování: $name…"))
        val t0 = System.nanoTime()
        val result = runCatching { work() }.getOrNull()
        val ms = (System.nanoTime() - t0) / 1_000_000
        lines += "$name: " + (result?.let(describe) ?: "FAILED") + ", $ms ms"
    }
    timed("Waze live map", { Waze.alerts(51.49, -0.15, 51.53, -0.08) }) { "${it.size} reports" }
    timed("Speed cameras (OpenStreetMap)", { Overpass.cameras(51.49, -0.15, 51.53, -0.08, speed = true, plate = true) }) { "${it.size} cameras" }

    timed("Oběhy.cz public status", { ObehyApi.Passenger.status() }) { status ->
        val freshness = status["realtime"].asMaps().orEmpty().joinToString { "${it["source"]}: ${it["last_seen"]}" }
        "API ${status["api_version"]}, release ${status["release_id"]}, feeds: $freshness"
    }

    return withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
            val file = File(dir, "Kite-diagnostics.zip")
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("diagnostics.txt")); zip.write(lines.joinToString("\n").toByteArray()); zip.closeEntry()
                map?.let { zip.putNextEntry(ZipEntry("map.png")); zip.write(it); zip.closeEntry() }
            }
            file
        }.getOrNull()
    }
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
        ctx.startActivity(Intent.createChooser(send, "Share diagnostics").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
