package app.kite.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.R
import app.kite.core.*

/** A full-screen first-launch page: scrolls cleanly with step progress and primary CTA always reachable. */
@Composable
private fun IntroPage(
    button: String,
    onButton: () -> Unit,
    enabled: Boolean = true,
    stepIndex: Int? = null,
    totalSteps: Int = 4,
    secondaryButton: Pair<String, () -> Unit>? = null,
    onBack: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(interfaceGround).m3AmbientGradient().pointerInput(Unit) { }.systemBarsPadding().imePadding()) {
        if (stepIndex != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (i in 0 until totalSteps) {
                    val active = i <= stepIndex
                    Box(
                        Modifier
                            .weight(if (i == stepIndex) 1.4f else 1f)
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(if (active) interfaceAccent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    )
                }
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            content()
            Spacer(Modifier.height(8.dp))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = onButton,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                shape = CircleShape,
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = interfaceAccent,
                    contentColor = interfaceOnAccent,
                ),
            ) {
                Text(button, fontSize = KType.headline, fontWeight = FontWeight.Bold)
            }
            if (secondaryButton != null) {
                TextButton(
                    onClick = secondaryButton.second,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
                ) {
                    Text(secondaryButton.first, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                }
            }
        }
    }
}

@Composable
private fun IntroOption(title: String, detail: String, icon: ImageVector, picked: Boolean, tap: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (picked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f) else interfaceSurface)
            .border(if (picked) 1.6.dp else 0.9.dp, if (picked) interfaceAccent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), shape)
            .tap(tap)
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        M3IconBadge(icon, if (picked) 0x2563EB else 0x526780, size = 40.dp, iconSize = 20.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
            Text(detail, fontSize = KType.subheadline, color = secondaryText)
        }
        Icon(if (picked) Icons.Filled.CheckCircle else Icons.Outlined.Circle, null, tint = if (picked) interfaceAccent else secondaryText, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun FeatureShowcaseCard(icon: ImageVector, title: String, detail: String, tint: Color) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(interfaceSurface)
            .border(0.9.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), shape)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(tint.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = primaryText)
            Text(detail, fontSize = 13.sp, color = secondaryText, lineHeight = 17.sp)
        }
    }
}

/** Polished 4-step first-launch onboarding wizard with deeper Kite blue branding and Simple/Advanced mode choice. */
@Composable
fun WelcomeScreen() {
    val s = AppSettings
    val context = LocalContext.current
    val dark = LocalDark.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    var token by rememberSaveable { mutableStateOf(s.mapboxPublicToken) }
    var simpleModeChoice by rememberSaveable { mutableStateOf(true) }
    var openOnly by rememberSaveable { mutableStateOf(false) }
    var wazeOn by rememberSaveable { mutableStateOf(true) }
    val value = token.trim()
    var chooseMapbox by rememberSaveable { mutableStateOf(value.isNotEmpty()) }
    val valid = chooseMapbox && MapboxDirections.isPublicToken(value)
    val kiteBlue = Vela.teal
    val kiteBlueLight = Vela.tealLight

    when (step) {
        0 -> {
            IntroPage(
                button = if (valid) kt("Continue with Mapbox", "Pokračovat s Mapboxem") else kt("Continue", "Pokračovat"),
                onButton = {
                    s.standardMap = chooseMapbox
                    s.mapboxEnabled = chooseMapbox && valid
                    if (valid) {
                        s.mapboxPublicToken = value
                        s.mapboxEnabled = true
                    }
                    step = 1
                },
                enabled = !chooseMapbox || valid,
                stepIndex = 0,
            ) {
                // Material 3 Expressive Hero header card
                val heroShape = RoundedCornerShape(28.dp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(heroShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), heroShape)
                        .padding(18.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(
                            Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .border(1.5.dp, MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.18f), RoundedCornerShape(18.dp)),
                        ) {
                            Image(painterResource(R.drawable.ic_launcher_bg), null, Modifier.fillMaxSize())
                            Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.fillMaxSize())
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Kite Driving", fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(
                                kt("Material 3 maps, live transit, radar & outdoor trails", "Material 3 mapy, živé MHD, radar i turistické trasy"),
                                fontSize = KType.subheadline,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
                MapAppearanceScene(mapPalette(dark), Modifier.fillMaxWidth().height(104.dp))
                Text(kt("Map engine", "Mapový engine"), color = primaryText, fontWeight = FontWeight.Bold)
                IntroOption("MapLibre", kt("OpenFreeMap · ready to use", "OpenFreeMap · bez účtu"),
                    Icons.Filled.Map, !chooseMapbox) { chooseMapbox = false }
                IntroOption("Mapbox", kt("Standard 3D · public token required", "Standard 3D · vyžaduje veřejný token"),
                    Icons.Filled.Layers, chooseMapbox) { chooseMapbox = true }
                if (chooseMapbox) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(kiteBlue.copy(alpha = if (dark) 0.20f else 0.09f))
                        .border(1.dp, (if (dark) kiteBlueLight else kiteBlue).copy(alpha = 0.32f), RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Key, null, tint = if (dark) kiteBlueLight else kiteBlue, modifier = Modifier.size(20.dp))
                        Text(kt("Connect Mapbox", "Připojit Mapbox"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                    Text(
                        kt(
                            "Unlocks 3D buildings, 3D Flyover tours, calibrated dark themes, live traffic routing and smooth 120Hz rendering.",
                            "Odemkne 3D budovy, 3D Flyover, kalibrované tmavé motivy, trasy podle provozu a plynulou 3D mapu.",
                        ),
                        fontSize = 13.sp,
                        color = secondaryText,
                        lineHeight = 17.sp,
                    )
                    Text(
                        kt("1. Open Mapbox  →  2. Copy public pk.… token  →  3. Paste below", "1. Otevři Mapbox  →  2. Zkopíruj veřejný pk.… token  →  3. Vlož níže"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (dark) kiteBlueLight else kiteBlue,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        label = { Text(localizeLabel("Mapbox public token")) },
                        placeholder = { Text("pk.…") },
                        isError = value.isNotBlank() && !valid,
                        trailingIcon = if (valid) {
                            { Icon(Icons.Filled.CheckCircle, null, tint = Color(0xFF16A34A)) }
                        } else null,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                            autoCorrectEnabled = false,
                        ),
                        supportingText = {
                            Text(
                                when {
                                    valid -> kt("Valid Mapbox public token connected!", "Platný veřejný Mapbox token je připraven!")
                                    value.isNotBlank() -> kt("Paste a complete public token starting with pk.", "Vlož celý veřejný token začínající pk.")
                                    else -> kt("Without a token, Kite uses free OpenFreeMap (you can add Mapbox anytime in Settings).", "Bez tokenu Kite použije bezplatný OpenFreeMap (Mapbox lze kdykoliv přidat v Nastavení).")
                                },
                            )
                        },
                    )
                    FilledTonalButton(
                        onClick = { context.open("https://account.mapbox.com/access-tokens/") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    ) {
                        Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(kt("Get free Mapbox token", "Získat bezplatný Mapbox token"), fontWeight = FontWeight.SemiBold)
                    }
                }
                }
            }
        }

        1 -> {
            IntroPage(
                button = kt("Next: Appearance", "Další: Vzhled"),
                onButton = { step = 2 },
                stepIndex = 1,
                secondaryButton = kt("Back", "Zpět") to { step = 0 },
                onBack = { step = 0 },
            ) {
                Text(kt("Choose your mode", "Vyber si režim"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
                Text(
                    kt(
                        "Start clean or unlock every engine and studio right away. You can switch anytime in Settings.",
                        "Začni čistě a přehledně, nebo rovnou odemkni všechny enginy a detailní volby. Režim můžeš kdykoliv přepnout v Nastavení.",
                    ),
                    fontSize = KType.subheadline,
                    color = secondaryText,
                )

                ModeOnboardingCard(
                    title = kt("Simple", "Simple"),
                    badge = kt("Recommended", "Doporučeno"),
                    subtitle = kt(
                        "Everything works great out of the box with a clean, streamlined interface.",
                        "Vše funguje rovnou jak má, čisté a přehledné rozhraní.",
                    ),
                    bullets = listOf(
                        kt("Vela Smart POI (Google + OSM) & live Czech transit (Oběhy + Transitous)", "Chytrá místa Vela (Google + OSM) a MHD Oběhy + Transitous"),
                        kt("All map layers in one clean view, zero technical clutter", "Všechny mapové vrstvy v jednom čistém přehledu bez balastu"),
                        kt("Streamlined everyday Settings (appearance, voice, offline, backup)", "Přehledné Nastavení jen s každodenními volbami"),
                    ),
                    icon = Icons.Filled.AutoAwesome,
                    picked = simpleModeChoice,
                    accent = if (dark) kiteBlueLight else kiteBlue,
                    onClick = { simpleModeChoice = true },
                )

                ModeOnboardingCard(
                    title = kt("Advanced", "Advanced"),
                    badge = null,
                    subtitle = kt(
                        "Full control over routing engines, layers, studios and fine tuning.",
                        "Plná kontrola nad enginy, vrstvami a detailním nastavením.",
                    ),
                    bullets = listOf(
                        kt("Choose routing & traffic providers, Overpass & Valhalla/DATEX URLs", "Výběr routing/traffic enginů, Overpass detaily a vlastní URL"),
                        kt("Fine map pin sliders, 3D scenery controls & full 3-tab Layers", "Jemné posuvníky pinů, 3D detaily a kompletní 3-záložkové Vrstvy"),
                        kt("Card studios, free-drag map controls editor & diagnostics", "Studia karet, volný editor tlačítek mapy a diagnostika"),
                    ),
                    icon = Icons.Filled.Tune,
                    picked = !simpleModeChoice,
                    accent = if (dark) kiteBlueLight else kiteBlue,
                    onClick = { simpleModeChoice = false },
                )
            }
        }

        2 -> {
            IntroPage(
                button = kt("Next: Data & alerts", "Další: Data a hlášení"),
                onButton = { step = 3 },
                stepIndex = 2,
                secondaryButton = kt("Back", "Zpět") to { step = 1 },
                onBack = { step = 1 },
            ) {
                Text(kt("Make it yours", "Přizpůsob si vzhled"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
                Text(
                    kt("Pick your favorite map icons, theme and typography. Every preview updates live.",
                        "Vyber si styl mapových ikonek, motiv a písmo. Náhled se okamžitě mění."),
                    fontSize = KType.subheadline,
                    color = secondaryText,
                )
                Box(Modifier.fillMaxWidth().height(106.dp).clip(RoundedCornerShape(18.dp))) {
                    MapAppearanceScene(mapPalette(dark), Modifier.fillMaxSize())
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        MapPinPreview(MapIcons.Sample.GOOGLE, s.mapPoiScalePercent)
                        MapPinPreview(MapIcons.Sample.OSM, s.mapPoiScalePercent)
                        MapPinPreview(MapIcons.Sample.SEARCH, s.resultIconPercent)
                        MapPinPreview(MapIcons.Sample.WAZE, s.wazeMapPercent)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(kt("Map icon pack", "Sada mapových ikonek"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    val currentTheme = s.markerTheme.takeIf { it in MarkerTheme.selectable } ?: MarkerTheme.MINIMAL
                    SettingChoiceCards(
                        options = MarkerTheme.selectable.map { theme ->
                            ChoiceOption(
                                theme,
                                when (theme) {
                                    MarkerTheme.MINIMAL -> kt("Minimal Crisp", "Minimal Crisp")
                                    MarkerTheme.VELA -> kt("Kite Pin", "Kite špendlík")
                                    MarkerTheme.M3_TONAL -> "Material 3"
                                    MarkerTheme.MODERN -> "Kite Modern"
                                    else -> theme.label
                                },
                                when (theme) {
                                    MarkerTheme.MINIMAL -> Icons.Filled.Circle
                                    MarkerTheme.VELA -> Icons.Filled.Place
                                    MarkerTheme.M3_TONAL -> Icons.Filled.Palette
                                    MarkerTheme.MODERN -> Icons.Filled.AutoAwesome
                                    else -> Icons.Filled.Circle
                                },
                            )
                        },
                        selected = currentTheme,
                        onSelect = { s.markerTheme = it },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(kt("App theme", "Motiv aplikace"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    SettingChoiceCards(
                        options = listOf(
                            ChoiceOption(ThemeMode.SYSTEM, kt("System", "Systém"), Icons.Filled.SettingsBrightness),
                            ChoiceOption(ThemeMode.LIGHT, kt("Light", "Světlý"), Icons.Filled.LightMode),
                            ChoiceOption(ThemeMode.DARK, kt("Dark", "Tmavý"), Icons.Filled.DarkMode),
                            ChoiceOption(ThemeMode.BLACK, kt("Pure black", "Čistě černý"), Icons.Filled.Contrast),
                        ),
                        selected = s.theme,
                        onSelect = { s.theme = it },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(kt("App font", "Písmo aplikace"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (font in AppFont.entries) {
                            val picked = s.appFont == font
                            val family = remember(font) { fontFamilyFor(font) }
                            Column(
                                Modifier
                                    .width(122.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (picked) interfaceAccent.copy(alpha = 0.14f) else interfaceSurface)
                                    .border(if (picked) 2.dp else 1.dp, if (picked) interfaceAccent else secondaryText.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                                    .tap { s.appFont = font }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text("Aa", fontFamily = family, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (picked) interfaceAccentText else primaryText)
                                Text(font.displayName, fontFamily = family, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        else -> {
            IntroPage(
                button = kt("Start exploring", "Začít používat"),
                onButton = {
                    s.standardMap = chooseMapbox
                    s.mapboxEnabled = chooseMapbox && valid
                    if (valid) {
                        s.mapboxPublicToken = value
                        s.mapboxEnabled = true
                    }
                    s.noGoogle = openOnly
                    s.waze = if (openOnly) false else wazeOn
                    s.simpleMode = simpleModeChoice
                    if (simpleModeChoice) s.applySimpleModeDefaults()
                    s.wazeAsked = true
                    s.welcomed = true
                },
                stepIndex = 3,
                secondaryButton = kt("Back", "Zpět") to { step = 2 },
                onBack = { step = 2 },
            ) {
                Text(kt("Search, routes & alerts", "Hledání, trasy a hlášení"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    IntroOption(
                        kt("Use Google when available", "Použít Google, kde je dostupný"),
                        kt("Adds rich place search, reviews, photos, Street View, traffic and routing.",
                            "Doplní bohaté hledání míst, recenze, fotky, Street View, provoz a plánování tras."),
                        Icons.Filled.AutoAwesome,
                        !openOnly,
                    ) { openOnly = false }
                    IntroOption(
                        kt("Continue without Google", "Pokračovat bez Googlu"),
                        kt("Uses open providers (OpenStreetMap, OSRM, Valhalla, Transitous). Mapbox stays available.",
                            "Použije otevřené zdroje (OpenStreetMap, OSRM, Valhalla, Transitous). Mapbox zůstává dostupný."),
                        Icons.Filled.Security,
                        openOnly,
                    ) { openOnly = true }
                }
                if (!openOnly) {
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(kt("Live Waze road alerts", "Živá dopravní hlášení Waze"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = primaryText)
                        Text("BETA", fontSize = KType.caption, fontWeight = FontWeight.ExtraBold, color = Color.White,
                            modifier = Modifier.clip(CircleShape).background(Color(0xFFF29900)).padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                    IntroOption(
                        kt("Turn on road alerts", "Zapnout dopravní hlášení"),
                        kt("Police, crashes, hazards and speed cameras on the map and along your drive.",
                            "Policie, nehody, nebezpečí a radary na mapě i při navigaci."),
                        Icons.Filled.NotificationsActive,
                        wazeOn,
                    ) { wazeOn = true }
                    IntroOption(
                        kt("Not now", "Teď ne"),
                        kt("Nothing is sent to Waze. You can turn it on anytime in Settings.",
                            "Nic se neposílá do Waze. Kdykoliv lze zapnout v Nastavení."),
                        Icons.Outlined.NotificationsOff,
                        !wazeOn,
                    ) { wazeOn = false }
                }
            }
        }
    }
}

@Composable
private fun ModeOnboardingCard(
    title: String,
    badge: String?,
    subtitle: String,
    bullets: List<String>,
    icon: ImageVector,
    picked: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (picked) accent.copy(alpha = 0.11f) else interfaceSurface)
            .border(if (picked) 2.dp else 1.dp, if (picked) accent else secondaryText.copy(alpha = 0.22f), RoundedCornerShape(20.dp))
            .tap(onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = if (picked) 0.22f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
                    if (badge != null) {
                        Text(
                            badge,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Vela.teal)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(subtitle, fontSize = 13.5.sp, color = secondaryText, lineHeight = 18.sp)
            }
            Icon(
                if (picked) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                null,
                tint = if (picked) accent else secondaryText,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (b in bullets) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Check, null, tint = accent, modifier = Modifier.padding(top = 2.dp).size(15.dp))
                    Text(b, fontSize = 12.5.sp, color = primaryText.copy(alpha = 0.88f), lineHeight = 16.sp)
                }
            }
        }
    }
}

/**
 * Asked once, after the welcome for existing users who haven't made the Waze choice yet.
 */
@Composable
fun WazeIntroScreen() {
    val s = AppSettings
    var on by remember { mutableStateOf(true) }
    val police = WazeAlert.Kind.POLICE in Waze.shares
    IntroPage(kt("Continue", "Pokračovat"), { s.waze = on; s.wazeAsked = true }) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            (if (police) listOf(WazeAlert.Kind.POLICE, WazeAlert.Kind.ACCIDENT, WazeAlert.Kind.HAZARD) else listOf(WazeAlert.Kind.CLOSURE)).forEach { WazeBadge(it, 56.dp) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(localizeLabel("Road alerts"), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = primaryText)
                Text("BETA", fontSize = KType.caption, fontWeight = FontWeight.ExtraBold, color = Color.White,
                    modifier = Modifier.clip(CircleShape).background(Color(0xFFF29900)).padding(horizontal = 8.dp, vertical = 3.dp))
            }
            Text(
                if (police) "Live police, crash and hazard reports from Waze drivers, on the map and as warnings while you drive, plus a police heat map and risk score."
                else "Live road closures from Waze, on the map and as warnings while you drive.",
                fontSize = 20.sp,
                color = secondaryText,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IntroOption("Turn on road alerts", "Kite asks Waze anonymously about the area you're looking at and your route. Reports Kite sees are kept only on this phone.",
                Icons.Filled.NotificationsActive, on) { on = true }
            IntroOption("Not now", "Nothing is sent to Waze.", Icons.Outlined.NotificationsOff, !on) { on = false }
        }
        Text(localizeLabel("This is a beta: Waze doesn't officially allow other apps to read its live map, so it may stop working. You can change this any time in Settings › Road alerts."),
            fontSize = KType.footnote, color = secondaryText)
    }
}
