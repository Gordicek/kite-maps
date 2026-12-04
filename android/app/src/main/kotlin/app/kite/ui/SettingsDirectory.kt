@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.Place
import kotlinx.coroutines.delay

internal enum class SettingsScreen(val en: String, val cs: String) {
    MENU("Settings", "Nastavení"),
    MAP("Map appearance", "Vzhled mapy"),
    CONTROLS("Map controls layout", "Rozložení tlačítek na mapě"),
    CONTENT("Map content & icons", "Obsah mapy a ikony"),
    OFFLINE("Offline maps", "Offline mapy"),
    ROUTING("Route planning & vehicle", "Plánování tras a vozidlo"),
    NAVIGATION("Navigation, voice & driving", "Navigace, hlas a jízda"),
    DRIVING("Driving", "Jízda autem"),
    GUIDANCE_STYLE("Guidance & arrow style", "Vzhled navigační karty a šipek"),
    TRANSIT("Walking & public transport", "Chůze a veřejná doprava"),
    TRAFFIC("Traffic & Waze", "Doprava a Waze"),
    CAMERAS("Cameras & road strip", "Radary, kamery a lišta"),
    ROAD_AHEAD("Road ahead strip", "Lišta před vámi"),
    APPEARANCE("App appearance", "Vzhled aplikace"),
    PLACES("Search & my places", "Vyhledávání a moje místa"),
    PLACE_CARD_STUDIO("Place card studio", "Editor karty místa"),
    INTEGRATIONS("Links & quick search", "Odkazy a systémové hledání"),
    LANGUAGE("Language & units", "Jazyk a jednotky"),
    ASSISTANT("AI assistant", "AI asistent"),
    PRIVACY("Data sources & privacy", "Zdroje dat a soukromí"),
    BACKUP("Backup & restore", "Záloha a obnovení"),
    ABOUT("About", "O aplikaci"),
    DIAGNOSTICS("Diagnostics", "Diagnostika");

    val title: String get() = kt(en, cs)
}

private data class MenuEntry(
    val screen: SettingsScreen, val en: String, val cs: String, val icon: ImageVector, val fallback: Long,
) {
    val detail: String get() = kt(en, cs)
}

private val menu = listOf(
    ("Map & layout" to "Mapa a rozložení") to listOf(
        MenuEntry(SettingsScreen.MAP, "Colors, 3D, terrain, satellite and performance", "Barvy, 3D zobrazení, terén, satelit a výkon", Icons.Filled.Map, 0x2874AA),
        MenuEntry(SettingsScreen.CONTROLS, "Add, remove and drag map icons for map & navigation", "Přidat, odebrat a přesunout ikonky pro mapu i navigaci", Icons.Filled.DashboardCustomize, 0x0F766E),
        MenuEntry(SettingsScreen.CONTENT, "Google & OSM places, density, icon packs and layers", "Místa Google i OSM, hustota, sady ikon a vrstvy", Icons.Filled.Layers, 0x526780),
        MenuEntry(SettingsScreen.OFFLINE, "Download and manage map areas", "Stažené oblasti a jejich správa", Icons.Filled.Download, 0x315E91),
    ),
    ("Navigation & travel" to "Navigace a cestování") to listOf(
        MenuEntry(SettingsScreen.ROUTING, "Vehicle, vignettes, tolls and route previews", "Vozidlo, dálniční známky, mýto a náhled trasy", Icons.Filled.Route, 0x117575),
        MenuEntry(SettingsScreen.NAVIGATION, "Voice, driving camera, lane & card studio, parking", "Hlas, jízdní kamera, studio karet a šipek, parkování", Icons.Filled.Navigation, 0x117575),
        MenuEntry(SettingsScreen.TRANSIT, "Walking guidance, departures and transfers", "Pěší navigace, odjezdy a přestupy", Icons.Filled.DirectionsTransit, 0x7251A1),
        MenuEntry(SettingsScreen.TRAFFIC, "Congestion, rain radar and Waze road reports", "Provoz, srážkový radar a hlášení Waze", Icons.Filled.WarningAmber, 0xAB4E37),
        MenuEntry(SettingsScreen.CAMERAS, "Speed radars, live cameras and road ahead bar", "Radary, živé kamery a lišta událostí před vámi", Icons.Filled.Speed, 0xDC2626),
    ),
    ("Personalization" to "Přizpůsobení") to listOf(
        MenuEntry(SettingsScreen.APPEARANCE, "Dark themes, fonts, Material 3 colors, motion and icon", "Tmavé motivy, písma, barvy Material 3, animace a ikona", Icons.Filled.Palette, 0x815797),
        MenuEntry(SettingsScreen.PLACES, "Search engine, Home/Work, shortcuts, place card studio & links", "Vyhledávač, Domů/Práce, zkratky, editor karty a odkazy", Icons.Filled.Search, 0x117575),
        MenuEntry(SettingsScreen.ASSISTANT, "Gemini, OpenRouter, API key and voice search", "Gemini, OpenRouter, API klíč a hlasové hledání", Icons.Filled.AutoAwesome, 0x7251A1),
        MenuEntry(SettingsScreen.LANGUAGE, "App language, voice and units", "Jazyk aplikace, hlas a jednotky", Icons.Filled.Translate, 0x136C7C),
    ),
    ("System & data" to "Systém a data") to listOf(
        MenuEntry(SettingsScreen.PRIVACY, "Mapbox, Google, route providers and tokens", "Mapbox, Google, poskytovatelé tras a tokeny", Icons.Filled.Storage, 0x526780),
        MenuEntry(SettingsScreen.BACKUP, "Export and restore saved places, shortcuts and settings", "Export a obnova uložených míst, zkratek a nastavení", Icons.Filled.Backup, 0x0F766E),
        MenuEntry(SettingsScreen.ABOUT, "Version, diagnostics, credits and licenses", "Verze, diagnostika, poděkování a licence", Icons.Filled.Info, 0x526780),
    ),
)

private val menuByScreen by lazy { menu.flatMap { it.second }.associateBy { it.screen } }

private fun menuEntryFor(screen: SettingsScreen): MenuEntry = menuByScreen[screen] ?: when (screen) {
    SettingsScreen.GUIDANCE_STYLE -> MenuEntry(screen, "Guidance cards, turn arrows and lane arrows", "Navigační karty, šipky odbočení a pruhy", Icons.Filled.AutoAwesome, 0x117575)
    SettingsScreen.ROAD_AHEAD -> MenuEntry(screen, "Events bar ahead, design, position and size", "Lišta událostí na trase, styl, poloha a velikost", Icons.Filled.ViewStream, 0x0F766E)
    SettingsScreen.PLACE_CARD_STUDIO -> MenuEntry(screen, "Visual place card & photo layout studio", "Vizuální editor karty místa a fotek", Icons.Filled.ViewAgenda, 0x0F766E)
    SettingsScreen.INTEGRATIONS -> MenuEntry(screen, "Google Maps links and Quick Search Launcher", "Odkazy Google Map a Quick Search Launcher", Icons.Filled.Link, 0x2563EB)
    SettingsScreen.DIAGNOSTICS -> MenuEntry(screen, "Diagnostics & service checks", "Diagnostika a kontrola služeb", Icons.Filled.BugReport, 0x64748B)
    SettingsScreen.DRIVING -> menuByScreen.getValue(SettingsScreen.NAVIGATION)
    else -> MenuEntry(screen, screen.en, screen.cs, Icons.Filled.Settings, 0x526780)
}

internal data class SettingMatch(
    val screen: SettingsScreen, val en: String, val cs: String, val aliases: String = "",
    val target: String = en,
) {
    val label: String get() = kt(en, cs)
    private val titleWords = settingsWords("$en $cs")
    private val words = titleWords + settingsWords("$aliases ${screen.en} ${screen.cs}")

    fun score(terms: List<String>): Int? {
        if (terms.any { term -> words.none { it.startsWith(term) } }) return null
        return terms.count { term -> titleWords.any { it.startsWith(term) } } * 3 +
            terms.count { term -> words.contains(term) }
    }
}

private val wordBreak = Regex("[^\\p{L}\\p{N}]+")

private val searchIndex = listOf(
    SettingMatch(SettingsScreen.ASSISTANT, "AI assistant", "AI asistent", "umělá inteligence Gemini OpenRouter Ollama API klíč smart search hlas"),
    SettingMatch(SettingsScreen.CONTENT, "Horizon Peaks", "Vrcholy na obzoru", "kopce hory obzor horizon peaks turistika hiking", "Horizon Peaks"),
    SettingMatch(SettingsScreen.APPEARANCE, "App font", "Písmo aplikace", "font písmo typografie nunito serif mono sans", "App font"),
    SettingMatch(SettingsScreen.MAP, "Detailed layers sheet", "Podrobný panel vrstev", "vrstvy layers jednoduchý složitý náhled", "Detailed layers sheet"),
    SettingMatch(SettingsScreen.CAMERAS, "Show speed cameras during guidance", "Radary při navigaci", "radar radary speedcam kamery měření"),
    SettingMatch(SettingsScreen.CAMERAS, "Speed cameras only while navigating", "Radary jen při navigaci", "radar navigace waze skrýt"),
    SettingMatch(SettingsScreen.CAMERAS, "Say when I'm over the speed limit", "Upozornění na překročení rychlosti", "rychlost limit audio"),
    SettingMatch(SettingsScreen.CAMERAS, "Surveillance cameras", "Bezpečnostní kamery", "cctv kamery dohled"),
    SettingMatch(SettingsScreen.CAMERAS, "License plate cameras", "Kamery na SPZ", "spz anpr číslo"),
    SettingMatch(SettingsScreen.CAMERAS, "Live cameras", "Živé kamery", "webkamery fotografie cctv"),
    SettingMatch(SettingsScreen.PLACE_CARD_STUDIO, "Place card studio", "Editor karty místa", "karta místa fotky karusel mřížka minimalistický vzhled styl tlačítka", "Place card studio"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Mapped warning signs", "Výstražné dopravní značky", "zvěř zvířata práce smyk zúžení děti zpomalovací práh", "Road ahead and map alerts"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Icons beside the line", "Ikony vedle čáry", "lišta road ahead události čísla"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Road ahead strip", "Lišta událostí před vámi", "ahead bar lišta události semafory radary"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Road ahead and map alerts", "Události na trase a upozornění", "semafory stopky přejezdy přechody hlášení"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Road ahead design", "Vzhled lišty událostí", "pás lajna karta"),
    SettingMatch(SettingsScreen.NAVIGATION, "Voice guidance", "Hlasová navigace", "hlas pokyny mluvení zvuk ztlumit voice"),
    SettingMatch(SettingsScreen.NAVIGATION, "Navigation controls layout", "Rozložení tlačítek v navigaci", "ikonky navigace tlačítka"),
    SettingMatch(SettingsScreen.NAVIGATION, "Mirror navigation controls & speedometer", "Prohodit strany tlačítek a rychloměru", "rychloměr vlevo vpravo prohodit zrcadlově"),
    SettingMatch(SettingsScreen.NAVIGATION, "Driving view when I set off", "Jízdní zobrazení po rozjezdu", "jízda auto kamera"),
    SettingMatch(SettingsScreen.NAVIGATION, "Map zoom while driving", "Přiblížení při jízdě", "zoom blíže dále kamera"),
    SettingMatch(SettingsScreen.NAVIGATION, "Closer view at motorway exits", "Detailní zobrazení sjezdů", "dálnice křižovatka"),
    SettingMatch(SettingsScreen.NAVIGATION, "Night mode in tunnels", "Noční režim v tunelech", "tunel dark tma"),
    SettingMatch(SettingsScreen.NAVIGATION, "Parking near destination", "Parkování u cíle", "parkovat parking zaparkovat"),
    SettingMatch(SettingsScreen.NAVIGATION, "Parking button on the map", "Tlačítko parkování na mapě", "parkování parkoviště parking"),
    SettingMatch(SettingsScreen.NAVIGATION, "Picture-in-picture", "Obraz v obraze", "pip plovoucí na výšku na šířku portrét široký"),
    SettingMatch(SettingsScreen.NAVIGATION, "Hold anywhere to add a stop", "Přidat zastávku podržením", "podržet dlouhý stisk waypoint"),
    SettingMatch(SettingsScreen.NAVIGATION, "Focus approach lanes before traffic lights", "Zvýraznit jízdní pruhy před křižovatkou", "pruhy světla semafory", "Focus approach lanes"),
    SettingMatch(SettingsScreen.NAVIGATION, "Places while navigating", "Místa během navigace", "poi značky"),
    SettingMatch(SettingsScreen.GUIDANCE_STYLE, "Guidance & arrow style", "Vzhled navigační karty a šipek", "náhled instrukce karta výrazná kompaktní vela pruhy šipka", "Guidance card style"),
    SettingMatch(SettingsScreen.GUIDANCE_STYLE, "Arrow style", "Styl navigační šipky", "arrow styl odbočka chevron trasa", "Arrow style"),
    SettingMatch(SettingsScreen.GUIDANCE_STYLE, "Vehicle marker", "Ikona vozidla", "auto šipka dodávka alfa marker"),
    SettingMatch(SettingsScreen.MAP, "Show FPS", "Zobrazovat FPS", "plynulost frametime lag zasekává snímky"),
    SettingMatch(SettingsScreen.MAP, "Map frame rate", "Snímková frekvence mapy", "fps hz 120 90 60 plynulost baterie refresh rate", "Map frame rate"),
    SettingMatch(SettingsScreen.MAP, "Efficient rendering", "Úsporné vykreslování", "výkon performance lag lehké sekání"),
    SettingMatch(SettingsScreen.MAP, "Map lighting", "Režim mapy", "světlý tmavý dark light tma noc slunce", "Map lighting"),
    SettingMatch(SettingsScreen.MAP, "Map colors", "Barvy mapy a náhled", "palety vzhled vlastní custom classic standard expressive", "Map colors"),
    SettingMatch(SettingsScreen.MAP, "Satellite imagery", "Zdroj satelitních snímků", "satelit google čúzk ortofoto esri", "Satellite imagery"),
    SettingMatch(SettingsScreen.MAP, "Refresh OSM map data", "Aktualizovat OSM mapová data", "osm mezipaměť cache obnovit"),
    SettingMatch(SettingsScreen.MAP, "Mapbox Standard", "Mapbox Standard", "provider 3d poskytovatel"),
    SettingMatch(SettingsScreen.MAP, "Default browsing view", "Výchozí pohled při prohlížení", "2d 3d perspektiva naklonění"),
    SettingMatch(SettingsScreen.MAP, "Default navigation view", "Výchozí pohled při navigaci", "2d 3d předvolba zoom"),
    SettingMatch(SettingsScreen.MAP, "Smooth camera when navigation starts", "Plynulý přechod při spuštění navigace", "animace kamera zoom přiblížení"),
    SettingMatch(SettingsScreen.MAP, "Tilt to 3D when opening a place", "Naklonit mapu při otevření místa", "3d karta náhled místa"),
    SettingMatch(SettingsScreen.MAP, "3D buildings", "3D budovy", "patra buildings domy"),
    SettingMatch(SettingsScreen.MAP, "3D terrain", "3D terén", "terrain povrch kopce"),
    SettingMatch(SettingsScreen.MAP, "Hillshade", "Stínování terénu", "stín terénu kopce"),
    SettingMatch(SettingsScreen.MAP, "Building shadows", "Stíny budov", "shadows"),
    SettingMatch(SettingsScreen.MAP, "Street lamps", "Pouliční lampy", "světla night osvětlení lampy"),
    SettingMatch(SettingsScreen.MAP, "Trees", "Stromy", "park vegetace"),
    SettingMatch(SettingsScreen.CONTROLS, "Map controls layout", "Rozložení tlačítek na mapě", "ikonky tlačítka layers vrstvy přiblížení oddálení poloha vlevo vpravo přesunout", ""),
    SettingMatch(SettingsScreen.CONTENT, "Google Maps places", "Místa na mapě", "body poi značky both obojí google osm", "Google Maps places"),
    SettingMatch(SettingsScreen.CONTENT, "Place density & zoom level", "Hustota a přiblížení míst", "množství ikon hustota přiblížení méně vyvážená vše", "Place density"),
    SettingMatch(SettingsScreen.CONTENT, "OpenStreetMap icon categories", "Kategorie míst OpenStreetMap", "osm carto poi voda toalety"),
    SettingMatch(SettingsScreen.CONTENT, "Icon pack", "Sada ikonek", "vela carto osm lucide material ikony značky", "Icon pack"),
    SettingMatch(SettingsScreen.CONTENT, "Map icon sizes", "Velikosti ikon na mapě", "velikost zvětšit zmenšit"),
    SettingMatch(SettingsScreen.CONTENT, "Hiking routes", "Turistické trasy", "turistika pěší hike stopy"),
    SettingMatch(SettingsScreen.CONTENT, "Cycling routes", "Cyklotrasy", "kolo cyklo biking"),
    SettingMatch(SettingsScreen.CONTENT, "Footpaths", "Pěší stezky", "chodníky chůze"),
    SettingMatch(SettingsScreen.CONTENT, "Cycleways", "Cyklostezky", "stezky kolo"),
    SettingMatch(SettingsScreen.CONTENT, "Public transport layer", "Vrstva veřejné dopravy", "mhd koleje tramvaj metro vlak"),
    SettingMatch(SettingsScreen.OFFLINE, "Offline maps", "Offline mapy", "stažení stáhnout stahování oblasti download region", ""),
    SettingMatch(SettingsScreen.ROUTING, "Vehicle & Vignettes", "Vozidlo a dálniční známky", "auto motorka dodávka karavan kamion dálniční známka mýto vignette", "Vehicle & Vignettes"),
    SettingMatch(SettingsScreen.ROUTING, "Default travel mode", "Výchozí způsob dopravy", "default auto kolo pěší", "Default travel mode"),
    SettingMatch(SettingsScreen.ROUTING, "Avoid tolls", "Vyhnout se mýtu", "platba poplatky známka"),
    SettingMatch(SettingsScreen.ROUTING, "Avoid highways", "Vyhnout se dálnicím", "dálnice motorways"),
    SettingMatch(SettingsScreen.ROUTING, "Offer a route without tolls", "Nabízet trasu bez mýta", "mýto dálnice alternativa"),
    SettingMatch(SettingsScreen.ROUTING, "Weather along the route", "Počasí na trase", "předpověď forecast déšť"),
    SettingMatch(SettingsScreen.ROUTING, "Prepare profile when guidance starts", "Přednačíst profil trasy", "výška stoupání elevation povrch"),
    SettingMatch(SettingsScreen.TRANSIT, "Nearby departures", "Odjezdy v okolí", "odjezdy vlak autobus tramvaj zastávky mhd"),
    SettingMatch(SettingsScreen.TRANSIT, "Notify before my stop", "Hlídač výstupní zastávky", "upozornění zastávka mhd"),
    SettingMatch(SettingsScreen.TRANSIT, "Walking side panel", "Boční panel při chůzi", "pěší semafory přechody"),
    SettingMatch(SettingsScreen.TRANSIT, "Learn my walking pace", "Učit se tempo chůze", "přestup walking tempo"),
    SettingMatch(SettingsScreen.TRAFFIC, "Traffic on the map", "Provoz na mapě", "kolony hustota doprava"),
    SettingMatch(SettingsScreen.TRAFFIC, "Live traffic on the route", "Aktuální provoz na trase", "zpoždění kolony"),
    SettingMatch(SettingsScreen.TRAFFIC, "Use Waze reports", "Hlášení Waze", "policie nehody uzavírky zácpy"),
    SettingMatch(SettingsScreen.TRAFFIC, "Rain radar", "Srážkový radar", "počasí radar déšť"),
    SettingMatch(SettingsScreen.TRAFFIC, "Police planes and helicopters", "Policejní letadla a vrtulníky", "vrtulník letadlo adsb"),
    SettingMatch(SettingsScreen.APPEARANCE, "App theme", "Barevný režim aplikace", "světlý tmavý dark light systém slunce", "App theme"),
    SettingMatch(SettingsScreen.APPEARANCE, "Reduced motion", "Omezit animace", "animace přechody otevírání zavírání motion", "Reduced motion"),
    SettingMatch(SettingsScreen.APPEARANCE, "Settings icon colors", "Barvy ikon nastavení", "barevné monochromatické ikony akcent"),
    SettingMatch(SettingsScreen.APPEARANCE, "AMOLED black", "AMOLED černá", "oled černý tmavý true black dark"),
    SettingMatch(SettingsScreen.APPEARANCE, "Overall appearance", "Celkový vzhled", "expressive material tapeta wallpaper motiv"),
    SettingMatch(SettingsScreen.APPEARANCE, "Dark interface panels", "Barva tmavých panelů", "černá dark černé karty"),
    SettingMatch(SettingsScreen.APPEARANCE, "Light interface panels", "Barva světlých panelů", "bílá karty"),
    SettingMatch(SettingsScreen.APPEARANCE, "Control accent", "Barva ovládacích prvků", "akcent tlačítka accent"),
    SettingMatch(SettingsScreen.PLACES, "Default search source", "Výchozí zdroj vyhledávání", "google obojí osm vyhledávač engine", "Default search source"),
    SettingMatch(SettingsScreen.PLACES, "Home & Work chips with live ETA", "Rychlé čipy Domů a Práce s časem", "domů práce home work eta dojezd čipy", "Home & Work chips"),
    SettingMatch(SettingsScreen.PLACES, "Categories in one button", "Kategorie v jednom tlačítku", "kategorie restaurace benzínky"),
    SettingMatch(SettingsScreen.PLACES, "Wait for popular times", "Počkat na obvyklou návštěvnost", "návštěvnost graf"),
    SettingMatch(SettingsScreen.PLACES, "Add shortcut", "Přidat zkratku", "launcher domov oblíbené shortcut"),
    SettingMatch(SettingsScreen.INTEGRATIONS, "Open Google Maps links in Kite", "Otevírat odkazy Google Maps v Kite", "odkazy url launcher quick search", "Open Google Maps links"),
    SettingMatch(SettingsScreen.LANGUAGE, "Language", "Jazyk", "čeština english překlad", "App language"),
    SettingMatch(SettingsScreen.LANGUAGE, "Voice search in Czech", "Hlasové vyhledávání v češtině", "diktování mikrofon"),
    SettingMatch(SettingsScreen.LANGUAGE, "Distance units", "Jednotky vzdálenosti", "kilometry míle km mph"),
    SettingMatch(SettingsScreen.PRIVACY, "Prefer Mapbox", "Upřednostnit Mapbox", "poskytovatel mapy provider"),
    SettingMatch(SettingsScreen.PRIVACY, "Mapbox public token", "Veřejný token Mapbox", "api key klíč"),
    SettingMatch(SettingsScreen.PRIVACY, "Use Kite without Google", "Používat Kite bez Googlu", "soukromí privacy"),
    SettingMatch(SettingsScreen.PRIVACY, "Route providers", "Poskytovatelé tras", "engine osrm valhalla mapbox google routing"),
    SettingMatch(SettingsScreen.BACKUP, "Backup & restore", "Záloha a obnovení", "export import json zálohovat obnovit", "Backup & restore"),
    SettingMatch(SettingsScreen.ABOUT, "Credits and data sources", "Poděkování a zdroje dat", "licence license zdroj gpl github"),
    SettingMatch(SettingsScreen.DIAGNOSTICS, "Share diagnostics", "Sdílet diagnostiku", "bug report test log diagnostika", "Diagnostics"),
)

private fun settingsWords(text: String): List<String> = Place.fold(text).split(wordBreak).filter(String::isNotBlank)

internal fun searchSettings(query: String): List<SettingMatch> {
    val terms = settingsWords(query)
    return if (terms.isEmpty()) searchIndex.take(4)
    else searchIndex.mapNotNull { entry -> entry.score(terms)?.let { entry to it } }
        .sortedByDescending { it.second }.map { it.first }.take(15)
}

internal val LocalSettingTarget = compositionLocalOf<String?> { null }

@Composable
internal fun Modifier.settingsTarget(title: String): Modifier {
    val target = LocalSettingTarget.current ?: return this
    if (Place.fold(localizeLabel(title)) != Place.fold(localizeLabel(target)) && Place.fold(title) != Place.fold(target)) return this
    val requester = remember { BringIntoViewRequester() }
    val highlight = interfaceAccent.copy(alpha = 0.12f)
    LaunchedEffect(target) {
        delay(140)
        requester.bringIntoView()
    }
    return bringIntoViewRequester(requester).background(highlight)
}

@Composable
internal fun SettingsMenu(open: (SettingsScreen, String?) -> Unit) {
    var query by remember { mutableStateOf("") }
    androidx.activity.compose.BackHandler(enabled = query.isNotEmpty()) { query = "" }
    val focus = LocalFocusManager.current
    fun visit(screen: SettingsScreen, target: String? = null) {
        focus.clearFocus()
        open(screen, target)
    }
    val hasQuery = remember(query) { settingsWords(query).isNotEmpty() }
    val matches = remember(query) { searchSettings(query) }
    TextField(
        value = query,
        onValueChange = { query = it },
        singleLine = true,
        shape = androidx.compose.foundation.shape.CircleShape,
        placeholder = { Text(kt("Search settings", "Hledat v nastavení"), color = secondaryText) },
        leadingIcon = { Icon(Icons.Filled.Search, null, tint = secondaryText) },
        trailingIcon = if (query.isNotEmpty()) ({ IconButton({ query = "" }) {
            Icon(Icons.Filled.Close, kt("Clear search", "Vymazat hledání"), tint = secondaryText)
        } }) else null,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = interfaceSurface,
            unfocusedContainerColor = interfaceSurface,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            focusedTextColor = primaryText,
            unfocusedTextColor = primaryText,
            cursorColor = interfaceAccentText,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    if (hasQuery) {
        SettingsGroup(kt("Search results", "Výsledky hledání")) {
            if (matches.isEmpty()) Text(kt("No settings found", "Žádná odpovídající nastavení"), Modifier.padding(16.dp),
                color = secondaryText)
            matches.forEachIndexed { index, result ->
                val item = menuEntryFor(result.screen)
                if (index > 0) HorizontalDivider(Modifier.padding(start = 62.dp))
                SettingsMenuRow(item, result.label, result.screen.title) { visit(result.screen, result.target.ifBlank { null }) }
            }
        }
        return
    }
    for ((heading, entries) in menu) {
        SettingsGroup(kt(heading.first, heading.second)) {
            entries.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 62.dp))
                SettingsMenuRow(item, item.screen.title, item.detail) { visit(item.screen) }
            }
        }
    }
}

@Composable
internal fun settingsIconPlate(original: Long, themeColor: Color? = LocalSettingsPalette.current?.secondary): Color {
    val mode = AppSettings.settingsIconColors
    val themed = AppSettings.interfacePalette == InterfacePalette.EXPRESSIVE
    val ink = when (mode) {
        SettingsIconColors.AUTOMATIC -> if (themed) themeColor else null
        SettingsIconColors.COLORFUL -> null
        SettingsIconColors.ACCENT -> interfaceAccent
        SettingsIconColors.MONOCHROME -> primaryText
    }
    return ink?.copy(alpha = if (mode == SettingsIconColors.MONOCHROME) 0.13f else 0.28f)
        ?.compositeOver(interfaceSurface) ?: Color(0xFF000000 or original)
}

@Composable
private fun SettingsMenuRow(item: MenuEntry, title: String, subtitle: String, open: () -> Unit) {
    val scheme = LocalSettingsPalette.current
    val themedColor = when (item.screen) {
        SettingsScreen.CONTENT, SettingsScreen.OFFLINE, SettingsScreen.PRIVACY, SettingsScreen.ABOUT, SettingsScreen.BACKUP -> scheme?.secondary
        SettingsScreen.TRANSIT, SettingsScreen.TRAFFIC, SettingsScreen.APPEARANCE, SettingsScreen.PLACE_CARD_STUDIO -> scheme?.tertiary
        else -> scheme?.primary
    }
    val plate = settingsIconPlate(item.fallback, themedColor)
    val tint = guidanceInk(plate)
    Row(Modifier.fillMaxWidth().tap(open).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(42.dp).background(plate, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
            Icon(item.icon, null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText)
            Text(subtitle, fontSize = KType.caption, color = secondaryText)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
    }
}
