@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*

@Composable
internal fun PreRouteCardStudioSettings() {
    val s = AppSettings
    val dark = LocalDark.current

    Column(
        Modifier.fillMaxSize(),
    ) {
        // 1. Pinned Live Interactive Preview at top (always visible while scrolling controls below, like PiP Studio)
        Box(
            Modifier
                .fillMaxWidth()
                .background(interfaceGround)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Surface(
                color = interfaceSurface,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 210.dp, max = 270.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(if (dark) Color(0xFF141B24) else Color(0xFFE7EEF5)),
                    ) {
                        // Stylized map & route preview backdrop
                        Canvas(Modifier.matchParentSize()) {
                            val w = size.width
                            val h = size.height
                            val roadColor = if (dark) Color(0xFF233041) else Color(0xFFFFFFFF)
                            val parkColor = if (dark) Color(0xFF192B24) else Color(0xFFD5E9D8)
                            drawCircle(parkColor, radius = w * 0.24f, center = Offset(w * 0.16f, h * 0.18f))
                            drawCircle(parkColor, radius = w * 0.20f, center = Offset(w * 0.85f, h * 0.22f))
                            drawLine(roadColor, Offset(0f, h * 0.22f), Offset(w, h * 0.16f), strokeWidth = 10f)
                            drawLine(roadColor, Offset(w * 0.35f, 0f), Offset(w * 0.48f, h * 0.55f), strokeWidth = 8f)
                            val route = Path().apply {
                                moveTo(w * 0.18f, h * 0.30f)
                                cubicTo(w * 0.38f, h * 0.10f, w * 0.62f, h * 0.30f, w * 0.82f, h * 0.14f)
                            }
                            drawPath(route, Color(0xFF1D4ED8), style = Stroke(width = 16f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            drawPath(route, Color(0xFF3B82F6), style = Stroke(width = 10f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            drawCircle(Color.White, radius = 11f, center = Offset(w * 0.18f, h * 0.30f))
                            drawCircle(Color(0xFF0EA5A4), radius = 7f, center = Offset(w * 0.18f, h * 0.30f))
                            drawCircle(Color.White, radius = 13f, center = Offset(w * 0.82f, h * 0.14f))
                            drawCircle(Color(0xFFEF4444), radius = 9f, center = Offset(w * 0.82f, h * 0.14f))
                        }
                        Surface(
                            color = interfaceSheet.copy(alpha = 0.92f),
                            shape = CircleShape,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Navigation, null, Modifier.size(13.dp), tint = interfaceAccentText)
                                Text(
                                    kt("Live preview · ${s.directionsCardStyle.title}", "Živý náhled · ${s.directionsCardStyle.title}"),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryText,
                                )
                            }
                        }

                        PreRouteLivePreviewCard(
                            style = s.directionsCardStyle,
                            compactHeader = s.directionsCompactHeader,
                            showModeTabs = s.directionsShowModeTabs,
                            showEtaClock = s.directionsShowEtaClock,
                            showTrafficPill = s.directionsShowTrafficPill,
                            showRouteSummary = s.directionsShowRouteSummary,
                            fullWidthStart = s.directionsFullWidthStart,
                            showTimePicker = s.directionsShowTimePicker,
                            showVehicleStrip = s.showVehicleProfileStrip,
                            showAlternatives = s.directionsShowAlternatives,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 10.dp, top = 46.dp, bottom = 8.dp),
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = secondaryText.copy(alpha = 0.12f))

        // Scrollable controls below the pinned preview
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .padding(bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {

        // 2. Style Presets Carousel (5 distinct styles)
        SettingsGroup(
            header = kt("Card layout style", "Styl karty před trasou"),
            footer = kt("Choose a visual preset, then fine-tune every metric and section below.", "Vyber základní styl a dole si dolad' každý údaj i sekci."),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DirectionsCardStyle.entries.forEach { preset ->
                    val selected = s.directionsCardStyle == preset
                    val border by animateColorAsState(
                        if (selected) interfaceAccent else secondaryText.copy(alpha = 0.2f),
                        label = "preset-border",
                    )
                    Surface(
                        onClick = { s.directionsCardStyle = preset },
                        shape = RoundedCornerShape(18.dp),
                        color = if (selected) interfaceAccent.copy(alpha = 0.12f) else interfaceGround,
                        border = BorderStroke(if (selected) 2.dp else 1.dp, border),
                        modifier = Modifier.width(142.dp),
                    ) {
                        Column(
                            Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MiniCardWireframe(preset, selected)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    preset.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) interfaceAccentText else primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(15.dp), tint = interfaceAccentText)
                                }
                            }
                            Text(
                                preset.subtitle,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = secondaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 3. Header & Metrics Customization
        SettingsGroup(header = kt("Header & metrics", "Hlavička a zobrazované údaje")) {
            ToggleRow(
                kt("Compact header height", "Kompaktnější hlavička"),
                Icons.Filled.Compress,
                0x2563EB,
                s.directionsCompactHeader,
                detail = kt("Tighter vertical spacing so more of the route map is visible.", "Menší výška horní části karty pro větší výhled na mapu."),
            ) { s.directionsCompactHeader = it }
            RowDivider()
            ToggleRow(
                kt("Show arrival clock", "Zobrazovat čas příjezdu"),
                Icons.Filled.Schedule,
                0x0F766E,
                s.directionsShowEtaClock,
            ) { s.directionsShowEtaClock = it }
            RowDivider()
            ToggleRow(
                kt("Show traffic delay badge", "Štítek provozu a zdržení"),
                Icons.Filled.Traffic,
                0xD97706,
                s.directionsShowTrafficPill,
            ) { s.directionsShowTrafficPill = it }
            RowDivider()
            ToggleRow(
                kt("Show road summary (via…)", "Zobrazovat přehled silnic (přes…)"),
                Icons.Filled.Signpost,
                0x475569,
                s.directionsShowRouteSummary,
            ) { s.directionsShowRouteSummary = it }
            RowDivider()
            ToggleRow(
                kt("Travel mode tabs in header", "Záložky dopravy v hlavičce"),
                Icons.Filled.DirectionsCar,
                0x2563EB,
                s.directionsShowModeTabs,
            ) { s.directionsShowModeTabs = it }
            RowDivider()
            ToggleRow(
                kt("Full-width Start button", "Široké tlačítko Spustit"),
                Icons.Filled.Navigation,
                0x16A34A,
                s.directionsFullWidthStart,
                detail = kt("Off uses a compact inline Start pill next to the ETA.", "Po vypnutí se zobrazí kompaktní tlačítko Start vedle času."),
            ) { s.directionsFullWidthStart = it }
        }

        // 4. Quick Controls & Strips
        SettingsGroup(header = kt("Quick strips", "Rychlé lišty pod hlavičkou")) {
            ToggleRow(
                kt("Depart / arrive time picker", "Výběr času odjezdu / příjezdu"),
                Icons.Filled.Schedule,
                0x0284C7,
                s.directionsShowTimePicker,
            ) { s.directionsShowTimePicker = it }
            RowDivider()
            ToggleRow(
                kt("Vehicle & vignette strip", "Lišta vozidla a dálniční známky"),
                Icons.Filled.Toll,
                0x0F766E,
                s.showVehicleProfileStrip,
            ) { s.showVehicleProfileStrip = it }
        }

        // 5. Cards & Extra Sections
        SettingsGroup(header = kt("Cards & route details", "Karty a detaily trasy")) {
            ToggleRow(
                kt("Show alternative route cards", "Zobrazovat karty alternativních tras"),
                Icons.Filled.AltRoute,
                0x0F766E,
                s.directionsShowAlternatives,
                detail = kt("Turn off to pick alternative routes directly on the map.", "Vypni, pokud alternativy raději vybíráš kliknutím přímo na mapě."),
            ) { s.directionsShowAlternatives = it }
            RowDivider()
            ToggleRow(
                kt("Expand steps by default", "Rozbalit kroky trasy automaticky"),
                Icons.Filled.FormatListNumbered,
                0x2563EB,
                s.directionsStepsExpanded,
            ) { s.directionsStepsExpanded = it }
            RowDivider()
            ToggleRow(
                kt("Arrival info & parking", "Informace o příjezdu a parkování"),
                Icons.Filled.LocalParking,
                0x16A34A,
                s.directionsShowArrivalInfo,
            ) { s.directionsShowArrivalInfo = it }
            RowDivider()
            ToggleRow(
                kt("Traffic cameras along route", "Dopravní kamery na trase"),
                Icons.Filled.Videocam,
                0x7C3AED,
                s.directionsShowLiveCams,
            ) { s.directionsShowLiveCams = it }
            RowDivider()
            ToggleRow(
                kt("Weather along the route", "Počasí na trase"),
                Icons.Filled.Cloud,
                0x2563EB,
                s.routeWeather,
            ) { s.routeWeather = it }
            RowDivider()
            ToggleRow(
                kt("Rehearse route button", "Tlačítko Přehrát trasu nanečisto"),
                Icons.Filled.PlayArrow,
                0xD97706,
                s.directionsShowRehearse,
            ) { s.directionsShowRehearse = it }
            RowDivider()
            ToggleRow(
                kt("Find Smart Parking button", "Tlačítko Chytrý vjezd / parkování"),
                Icons.Filled.LocalParking,
                0x0F766E,
                s.directionsShowSmartParking,
                detail = kt("Compact button to look up smart parking or entrance before driving.", "Kompaktní tlačítko pro vyhledání chytrého vjezdu či parkoviště před trasou."),
            ) { s.directionsShowSmartParking = it }
            RowDivider()
            ToggleRow(
                kt("Offline map download button", "Tlačítko Stáhnout mapu podél trasy"),
                Icons.Filled.Download,
                0x0F766E,
                s.directionsShowOfflineDownload,
            ) { s.directionsShowOfflineDownload = it }
        }

        ResetSettingsButton(kt("Reset pre-route card studio", "Obnovit výchozí kartu před trasou")) {
            s.resetPreRouteCard()
        }
        }
    }
}

@Composable
private fun MiniCardWireframe(style: DirectionsCardStyle, selected: Boolean) {
    val accent = if (selected) interfaceAccent else interfaceAccent.copy(alpha = 0.55f)
    val muted = secondaryText.copy(alpha = 0.28f)
    Box(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(interfaceSheet)
            .padding(7.dp),
    ) {
        when (style) {
            DirectionsCardStyle.MATERIAL3 -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.width(46.dp).height(11.dp).clip(CircleShape).background(accent))
                    Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(muted))
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(CircleShape)
                        .background(muted.copy(alpha = 0.22f))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(accent.copy(alpha = 0.35f)))
                    repeat(3) { Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(Color.Transparent)) }
                }
                Box(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape).background(accent.copy(alpha = 0.85f)))
            }
            DirectionsCardStyle.CLASSIC -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.width(52.dp).height(11.dp).clip(RoundedCornerShape(4.dp)).background(accent))
                Box(Modifier.width(84.dp).height(5.dp).clip(CircleShape).background(muted))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(3) { Box(Modifier.weight(1f).height(8.dp).clip(CircleShape).background(muted)) }
                }
                Box(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape).background(accent.copy(alpha = 0.85f)))
            }
            DirectionsCardStyle.AIR, DirectionsCardStyle.CLEAN_VELA -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.width(42.dp).height(11.dp).clip(CircleShape).background(accent))
                    Box(Modifier.weight(1f).height(7.dp).clip(CircleShape).background(muted))
                    Box(Modifier.width(26.dp).height(13.dp).clip(CircleShape).background(accent))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.width(34.dp).height(9.dp).clip(CircleShape).background(accent.copy(alpha = 0.25f)))
                    Box(Modifier.width(44.dp).height(9.dp).clip(CircleShape).background(muted))
                }
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(6.dp)).background(muted.copy(alpha = 0.45f)))
            }
            DirectionsCardStyle.COMPACT_BAR -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(muted.copy(alpha = 0.28f))
                        .padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.width(40.dp).height(10.dp).clip(CircleShape).background(accent))
                        Box(Modifier.width(60.dp).height(5.dp).clip(CircleShape).background(muted))
                    }
                    Box(Modifier.width(30.dp).height(18.dp).clip(CircleShape).background(accent))
                }
            }
            DirectionsCardStyle.INK, DirectionsCardStyle.SPLIT_DASHBOARD -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(6.dp)).background(accent.copy(alpha = 0.2f)))
                    Box(Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(6.dp)).background(muted.copy(alpha = 0.35f)))
                    Box(Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(6.dp)).background(muted.copy(alpha = 0.35f)))
                }
                Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(accent))
            }
            DirectionsCardStyle.IMMERSIVE_GLASS -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Brush.horizontalGradient(listOf(accent, accent.copy(alpha = 0.65f)))),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.weight(1f).height(11.dp).clip(CircleShape).background(muted))
                    Box(Modifier.weight(1f).height(11.dp).clip(CircleShape).background(accent.copy(alpha = 0.35f)))
                }
            }
        }
    }
}

@Composable
private fun PreRouteLivePreviewCard(
    style: DirectionsCardStyle,
    compactHeader: Boolean,
    showModeTabs: Boolean,
    showEtaClock: Boolean,
    showTrafficPill: Boolean,
    showRouteSummary: Boolean,
    fullWidthStart: Boolean,
    showTimePicker: Boolean,
    showVehicleStrip: Boolean,
    showAlternatives: Boolean,
    modifier: Modifier = Modifier,
) {
    val cardShape = when (style) {
        DirectionsCardStyle.AIR, DirectionsCardStyle.CLEAN_VELA -> RoundedCornerShape(26.dp)
        DirectionsCardStyle.COMPACT_BAR -> RoundedCornerShape(22.dp)
        DirectionsCardStyle.INK -> RoundedCornerShape(10.dp)
        DirectionsCardStyle.IMMERSIVE_GLASS -> RoundedCornerShape(24.dp)
        else -> RoundedCornerShape(22.dp)
    }
    val padV = if (compactHeader || style == DirectionsCardStyle.COMPACT_BAR) 10.dp else 14.dp
    Surface(
        modifier = modifier.animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)),
        shape = cardShape,
        color = interfaceSheet.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, if (style == DirectionsCardStyle.IMMERSIVE_GLASS) interfaceAccent.copy(alpha = 0.35f) else secondaryText.copy(alpha = 0.14f)),
        shadowElevation = 8.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = padV),
            verticalArrangement = Arrangement.spacedBy(if (compactHeader) 6.dp else 9.dp),
        ) {
            // Drag handle
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(30.dp, 3.5.dp)
                    .clip(CircleShape)
                    .background(secondaryText.copy(alpha = 0.35f)),
            )

            when (style) {
                DirectionsCardStyle.IMMERSIVE_GLASS -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.horizontalGradient(listOf(interfaceAccent.copy(alpha = 0.22f), interfaceAccent.copy(alpha = 0.08f))))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("38 min", fontSize = if (compactHeader) 26.sp else 32.sp, fontWeight = FontWeight.ExtraBold, color = interfaceAccentText)
                                Text(
                                    buildString {
                                        append("46 km")
                                        if (showEtaClock) append(kt(" · arrive 14:42", " · příjezd 14:42"))
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = primaryText,
                                )
                                if (showRouteSummary) {
                                    Text(kt("via D1 · Fastest", "přes D1 · Nejrychlejší"), fontSize = 11.sp, color = secondaryText)
                                }
                            }
                            if (!fullWidthStart) {
                                PreviewGoPill(compact = false)
                            }
                        }
                    }
                }
                DirectionsCardStyle.INK, DirectionsCardStyle.SPLIT_DASHBOARD -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PreviewMetricTile(kt("Time", "Čas"), "38 min", interfaceAccentText, Modifier.weight(1f))
                        PreviewMetricTile(kt("Distance", "Vzdálenost"), "46 km", primaryText, Modifier.weight(1f))
                        if (showEtaClock) {
                            PreviewMetricTile(kt("Arrival", "Příjezd"), "14:42", primaryText, Modifier.weight(1f))
                        }
                    }
                    if (showTrafficPill || showRouteSummary) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (showTrafficPill) PreviewStatusPill(kt("Light traffic", "Plynulý provoz"), Color(0xFF16A34A))
                            if (showRouteSummary) Text(kt("via D1 / E50", "přes D1 / E50"), fontSize = 12.sp, color = secondaryText)
                        }
                    }
                }
                DirectionsCardStyle.COMPACT_BAR -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("38 min", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = interfaceAccentText)
                                if (showTrafficPill) PreviewStatusPill("+2m", Color(0xFFD97706))
                            }
                            Text(
                                buildString {
                                    append("46 km")
                                    if (showEtaClock) append(" · 14:42")
                                    if (showRouteSummary) append(" · D1")
                                },
                                fontSize = 12.sp,
                                color = secondaryText,
                                maxLines = 1,
                            )
                        }
                        PreviewGoPill(compact = true)
                    }
                }
                DirectionsCardStyle.MATERIAL3, DirectionsCardStyle.AIR, DirectionsCardStyle.CLEAN_VELA -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("38 min", fontSize = if (compactHeader) 28.sp else 34.sp, fontWeight = FontWeight.Black, color = primaryText)
                                Text("46 km", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = secondaryText, modifier = Modifier.padding(bottom = 4.dp))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (showEtaClock) PreviewStatusPill(kt("ETA 14:42", "Příjezd 14:42"), interfaceAccent)
                                if (showTrafficPill) PreviewStatusPill(kt("Clear", "Plynulé"), Color(0xFF16A34A))
                                if (showRouteSummary) Text("D1", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
                            }
                        }
                        if (!fullWidthStart) PreviewGoPill(compact = false)
                    }
                }
                DirectionsCardStyle.CLASSIC -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("38 min", fontSize = if (compactHeader) 28.sp else 36.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF16A34A))
                            Text(
                                buildString {
                                    append("46 km")
                                    if (showEtaClock) append(kt(" · arrive 14:42", " · příjezd v 14:42"))
                                },
                                fontSize = 14.sp,
                                color = secondaryText,
                            )
                            if (showRouteSummary || showTrafficPill) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (showRouteSummary) Text(kt("via D1", "přes D1"), fontSize = 12.sp, color = secondaryText)
                                    if (showTrafficPill) PreviewStatusPill(kt("Light traffic", "Plynulý provoz"), Color(0xFF16A34A))
                                }
                            }
                        }
                        if (!fullWidthStart) PreviewGoPill(compact = false)
                    }
                }
            }

            if (showModeTabs && style != DirectionsCardStyle.COMPACT_BAR) {
                if (style == DirectionsCardStyle.MATERIAL3) {
                    M3BlobModeBar(
                        items = listOf(
                            M3BlobItem(Icons.Filled.DirectionsCar, "38m"),
                            M3BlobItem(Icons.Filled.DirectionsBike, "1h 55m"),
                            M3BlobItem(Icons.Filled.DirectionsWalk, "9h"),
                            M3BlobItem(Icons.Filled.DirectionsTransit, "52m"),
                        ),
                        selectedIndex = 0,
                        height = 36.dp,
                        onSelect = {},
                    )
                } else {
                    val modeShape = when (style) {
                        DirectionsCardStyle.INK, DirectionsCardStyle.SPLIT_DASHBOARD -> RoundedCornerShape(10.dp)
                        DirectionsCardStyle.IMMERSIVE_GLASS -> RoundedCornerShape(12.dp)
                        DirectionsCardStyle.CLASSIC -> RoundedCornerShape(12.dp)
                        else -> CircleShape
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Icons.Filled.DirectionsCar to "38m",
                            Icons.Filled.DirectionsBike to "1h 55m",
                            Icons.Filled.DirectionsWalk to "9h",
                            Icons.Filled.DirectionsTransit to "52m",
                        ).forEachIndexed { i, (icon, label) ->
                            val active = i == 0
                            val solidActive = style == DirectionsCardStyle.CLASSIC || style == DirectionsCardStyle.SPLIT_DASHBOARD
                            val bg = when {
                                active && solidActive -> interfaceAccent
                                active -> interfaceAccent.copy(alpha = 0.18f)
                                style == DirectionsCardStyle.IMMERSIVE_GLASS -> interfaceSurface.copy(alpha = 0.8f)
                                else -> interfaceSurface
                            }
                            val fg = when {
                                active && solidActive -> interfaceOnAccent
                                active -> interfaceAccentText
                                else -> secondaryText
                            }
                            Surface(
                                shape = modeShape,
                                color = bg,
                                border = if (style != DirectionsCardStyle.CLASSIC) BorderStroke(
                                    1.dp,
                                    if (active) interfaceAccent else secondaryText.copy(alpha = 0.16f),
                                ) else null,
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(
                                    Modifier.padding(vertical = 5.dp, horizontal = 3.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(icon, null, Modifier.size(12.dp), tint = fg)
                                    Spacer(Modifier.width(3.dp))
                                    Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            if (showTimePicker || showVehicleStrip) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (showTimePicker) PreviewMiniChip(Icons.Filled.Schedule, kt("Now", "Teď"))
                    if (showVehicleStrip) PreviewMiniChip(Icons.Filled.Toll, kt("Car · Vignette", "Auto · Známka"))
                }
            }

            if (showAlternatives && style != DirectionsCardStyle.COMPACT_BAR) {
                val altShape = RoundedCornerShape(
                    when (style) {
                        DirectionsCardStyle.INK, DirectionsCardStyle.SPLIT_DASHBOARD -> 10.dp
                        DirectionsCardStyle.AIR, DirectionsCardStyle.CLEAN_VELA -> 16.dp
                        else -> 12.dp
                    },
                )
                val solidSel = style == DirectionsCardStyle.CLASSIC || style == DirectionsCardStyle.SPLIT_DASHBOARD
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        color = if (solidSel) interfaceAccent else interfaceAccent.copy(alpha = 0.14f),
                        shape = altShape,
                        border = BorderStroke(1.2.dp, interfaceAccent),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                            Text("38 min", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (solidSel) interfaceOnAccent else interfaceAccentText)
                            Text("via D1 · 46 km", fontSize = 10.sp, color = if (solidSel) interfaceOnAccent.copy(alpha = 0.85f) else secondaryText)
                        }
                    }
                    Surface(
                        color = interfaceSurface,
                        shape = altShape,
                        border = if (style != DirectionsCardStyle.CLASSIC) BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)) else null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                            Text("44 min (+6)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                            Text("via I/46 · 43 km", fontSize = 10.sp, color = secondaryText)
                        }
                    }
                }
            }

            if (fullWidthStart && style != DirectionsCardStyle.COMPACT_BAR) {
                val startShape = when (style) {
                    DirectionsCardStyle.INK, DirectionsCardStyle.SPLIT_DASHBOARD -> RoundedCornerShape(12.dp)
                    DirectionsCardStyle.IMMERSIVE_GLASS -> RoundedCornerShape(16.dp)
                    else -> CircleShape
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(startShape)
                        .background(interfaceAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Navigation, null, Modifier.size(16.dp), tint = interfaceOnAccent)
                        Text(kt("Start", "Spustit"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent)
                    }
                }
            }

            // Preview bottom utility row (Steps · Rehearse · Share) reflecting the chosen style
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val utilShape = when (style) {
                    DirectionsCardStyle.INK, DirectionsCardStyle.SPLIT_DASHBOARD -> RoundedCornerShape(10.dp)
                    DirectionsCardStyle.COMPACT_BAR -> RoundedCornerShape(10.dp)
                    else -> CircleShape
                }
                listOf(
                    Icons.Filled.FormatListNumbered to kt("Steps", "Kroky"),
                    Icons.Filled.PlayArrow to kt("Rehearse", "Nanečisto"),
                    Icons.Filled.Share to kt("Share", "Sdílet"),
                ).forEach { (ic, lbl) ->
                    Surface(
                        shape = utilShape,
                        color = if (style == DirectionsCardStyle.IMMERSIVE_GLASS) interfaceAccent.copy(alpha = 0.12f) else interfaceSurface,
                        border = if (style != DirectionsCardStyle.CLASSIC) BorderStroke(
                            1.dp,
                            if (style == DirectionsCardStyle.IMMERSIVE_GLASS) interfaceAccent.copy(alpha = 0.28f) else secondaryText.copy(alpha = 0.16f),
                        ) else null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            Modifier.padding(vertical = 5.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(ic, null, Modifier.size(11.dp), tint = interfaceAccentText)
                            Text(lbl, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewMetricTile(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = interfaceSurface,
    ) {
        Column(Modifier.padding(horizontal = 9.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, fontSize = 10.sp, color = secondaryText, maxLines = 1)
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = valueColor, maxLines = 1)
        }
    }
}

@Composable
private fun PreviewStatusPill(text: String, color: Color) {
    Text(
        text,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun PreviewMiniChip(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(interfaceSurface)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(12.dp), tint = interfaceAccentText)
        Text(text, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
    }
}

@Composable
private fun PreviewGoPill(compact: Boolean) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(interfaceAccent)
            .padding(horizontal = if (compact) 12.dp else 14.dp, vertical = if (compact) 8.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Navigation, null, Modifier.size(15.dp), tint = interfaceOnAccent)
        Text(kt("Go", "Jet"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent)
    }
}
