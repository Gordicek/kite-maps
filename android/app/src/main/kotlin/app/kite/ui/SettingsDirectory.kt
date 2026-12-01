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
import androidx.compose.ui.focus.onFocusChanged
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
    CONTENT("Map content", "Obsah mapy"),
    OFFLINE("Offline maps", "Offline mapy"),
    ROUTING("Route planning", "Plánování tras"),
    NAVIGATION("Navigation & voice", "Navigace a hlas"),
    DRIVING("Driving", "Jízda autem"),
    TRANSIT("Walking & public transport", "Chůze a veřejná doprava"),
    TRAFFIC("Traffic & Waze", "Doprava a Waze"),
    CAMERAS("Speed & live cameras", "Radary a kamery"),
    ROAD_AHEAD("Road ahead strip", "Lišta před vámi"),
    APPEARANCE("App appearance", "Vzhled aplikace"),
    PLACES("Search & my places", "Vyhledávání a moje místa"),
    LANGUAGE("Language & units", "Jazyk a jednotky"),
    PRIVACY("Data sources & privacy", "Zdroje dat a soukromí"),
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
        MenuEntry(SettingsScreen.MAP, "Colors, 3D, terrain and performance", "Barvy, 3D zobrazení, terén a výkon", Icons.Filled.Map, 0x2874AA),
        MenuEntry(SettingsScreen.CONTROLS, "Add, remove and drag map icons for map & navigation", "Přidat, odebrat a přesunout ikonky pro mapu i navigaci", Icons.Filled.DashboardCustomize, 0x0F766E),
        MenuEntry(SettingsScreen.CONTENT, "Google & OSM places, icon packs and layers", "Místa Google i OSM, sady ikon a vrstvy", Icons.Filled.Layers, 0x526780),
        MenuEntry(SettingsScreen.OFFLINE, "Download and manage map areas", "Stažené oblasti a jejich správa", Icons.Filled.Download, 0x315E91),
    ),
    ("Navigation & travel" to "Navigace a cestování") to listOf(
        MenuEntry(SettingsScreen.ROUTING, "Auto Mapbox + Google routes, tolls and previews", "Automatické trasy Mapbox + Google, mýto a náhled", Icons.Filled.Route, 0x117575),
        MenuEntry(SettingsScreen.NAVIGATION, "Instructions, arrows, voice and picture-in-picture", "Pokyny, šipky, hlas a obraz v obraze", Icons.Filled.Navigation, 0x117575),
        MenuEntry(SettingsScreen.DRIVING, "Driving camera, zoom levels and parking", "Jízdní kamera, přiblížení a parkování", Icons.Filled.DirectionsCar, 0x285EC0),
        MenuEntry(SettingsScreen.TRANSIT, "Walking guidance, departures and transfers", "Pěší navigace, odjezdy a přestupy", Icons.Filled.DirectionsTransit, 0x7251A1),
        MenuEntry(SettingsScreen.TRAFFIC, "Congestion, rain radar and Waze road reports", "Provoz, srážkový radar a hlášení Waze", Icons.Filled.WarningAmber, 0xAB4E37),
        MenuEntry(SettingsScreen.CAMERAS, "Speed radars, voice alerts, plate & live cameras", "Radary, hlasová upozornění, SPZ a živé kamery", Icons.Filled.Speed, 0xDC2626),
        MenuEntry(SettingsScreen.ROAD_AHEAD, "Events bar ahead, design, position and size", "Lišta událostí na trase, styl, poloha a velikost", Icons.Filled.ViewStream, 0x0F766E),
    ),
    ("Personalization" to "Přizpůsobení") to listOf(
        MenuEntry(SettingsScreen.APPEARANCE, "Dark themes, Material 3 colors and icon", "Tmavé motivy, barvy Material 3 a ikona", Icons.Filled.Palette, 0x815797),
        MenuEntry(SettingsScreen.PLACES, "Search bar, favorites and shortcuts", "Vyhledávání, oblíbená místa a zkratky", Icons.Filled.Search, 0x117575),
        MenuEntry(SettingsScreen.LANGUAGE, "App language, voice and units", "Jazyk aplikace, hlas a jednotky", Icons.Filled.Translate, 0x136C7C),
    ),
    ("System" to "Systém") to listOf(
        MenuEntry(SettingsScreen.PRIVACY, "Mapbox, Google, route providers and tokens", "Mapbox, Google, poskytovatelé tras a tokeny", Icons.Filled.Storage, 0x526780),
        MenuEntry(SettingsScreen.ABOUT, "Version, diagnostics, credits and licenses", "Verze, diagnostika, poděkování a licence", Icons.Filled.Info, 0x526780),
    ),
)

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
    SettingMatch(SettingsScreen.CAMERAS, "Speed cameras", "Rychlostní radary", "radar radary speedcam kamery měření"),
    SettingMatch(SettingsScreen.CAMERAS, "Speed cameras only while navigating", "Radary jen při navigaci", "radar navigace waze skrýt"),
    SettingMatch(SettingsScreen.PLACES, "Place card appearance", "Vzhled karty místa", "karta místa fotky karusel mřížka minimalistický vzhled styl"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Road ahead strip", "Lišta událostí před vámi", "ahead bar lišta události semafory radary"),
    SettingMatch(SettingsScreen.NAVIGATION, "Voice guidance", "Hlasová navigace", "hlas pokyny mluvení zvuk ztlumit voice"),
    SettingMatch(SettingsScreen.DRIVING, "Parking near destination", "Parkování u cíle", "parkovat parking zaparkovat"),
    SettingMatch(SettingsScreen.DRIVING, "Parking button on the map", "Tlačítko parkování na mapě", "parkování parkoviště parking"),
    SettingMatch(SettingsScreen.MAP, "Show FPS", "Zobrazovat FPS", "plynulost frametime lag zasekává snímky"),
    SettingMatch(SettingsScreen.MAP, "Map frame rate", "Snímková frekvence mapy", "fps hz 120 90 60 plynulost baterie refresh rate"),
    SettingMatch(SettingsScreen.MAP, "Reduced motion", "Omezit animace", "animace přechody otevírání zavírání motion"),
    SettingMatch(SettingsScreen.MAP, "Efficient rendering", "Úsporné vykreslování", "výkon performance lag lehké sekání"),
    SettingMatch(SettingsScreen.MAP, "Map lighting", "Režim mapy", "světlý tmavý dark light tma noc slunce", "Map lighting"),
    SettingMatch(SettingsScreen.MAP, "Map colors", "Barvy mapy a náhled", "palety vzhled vlastní custom classic standard expressive"),
    SettingMatch(SettingsScreen.MAP, "Mapbox Standard", "Mapbox Standard", "provider 3d poskytovatel"),
    SettingMatch(SettingsScreen.MAP, "3D buildings", "3D budovy", "patra buildings domy"),
    SettingMatch(SettingsScreen.MAP, "3D terrain", "3D terén", "terrain povrch kopce"),
    SettingMatch(SettingsScreen.MAP, "Hillshade", "Stínování terénu", "stín terénu kopce"),
    SettingMatch(SettingsScreen.MAP, "Building shadows", "Stíny budov", "shadows"),
    SettingMatch(SettingsScreen.MAP, "Street lamps", "Pouliční lampy", "světla night osvětlení lampy"),
    SettingMatch(SettingsScreen.MAP, "Trees", "Stromy", "park vegetace"),
    SettingMatch(SettingsScreen.CONTROLS, "Map controls layout", "Rozložení tlačítek na mapě", "ikonky tlačítka layers vrstvy přiblížení oddálení poloha vlevo vpravo přesunout", ""),
    SettingMatch(SettingsScreen.CONTENT, "Google Maps places", "Místa z Google Maps", "body poi značky both obojí"),
    SettingMatch(SettingsScreen.CONTENT, "OpenStreetMap icon categories", "Kategorie míst OpenStreetMap", "osm carto poi voda toalety"),
    SettingMatch(SettingsScreen.CONTENT, "Icon pack", "Sada ikon", "vela carto osm lucide material ikony značky"),
    SettingMatch(SettingsScreen.CONTENT, "Hiking routes", "Turistické trasy", "turistika pěší hike stopy"),
    SettingMatch(SettingsScreen.CONTENT, "Cycling routes", "Cyklotrasy", "kolo cyklo biking"),
    SettingMatch(SettingsScreen.OFFLINE, "Offline maps", "Offline mapy", "stažení stáhnout stahování oblasti download region", ""),
    SettingMatch(SettingsScreen.ROUTING, "Default travel mode", "Výchozí způsob dopravy", "default auto kolo pěší"),
    SettingMatch(SettingsScreen.ROUTING, "Avoid tolls", "Vyhnout se mýtu", "platba poplatky známka"),
    SettingMatch(SettingsScreen.ROUTING, "Avoid highways", "Vyhnout se dálnicím", "dálnice motorways"),
    SettingMatch(SettingsScreen.ROUTING, "Weather along the route", "Počasí na trase", "předpověď forecast déšť"),
    SettingMatch(SettingsScreen.ROUTING, "Prepare profile when guidance starts", "Přednačíst profil trasy", "výška stoupání elevation povrch"),
    SettingMatch(SettingsScreen.NAVIGATION, "Picture-in-picture", "Obraz v obraze", "pip plovoucí na výšku portrét"),
    SettingMatch(SettingsScreen.NAVIGATION, "Hold anywhere to add a stop", "Přidat zastávku podržením", "podržet dlouhý stisk waypoint"),
    SettingMatch(SettingsScreen.NAVIGATION, "Places while navigating", "Místa během navigace", "poi značky"),
    SettingMatch(SettingsScreen.NAVIGATION, "Guidance card style", "Vzhled navigačních pokynů", "náhled instrukce karta výrazná kompaktní"),
    SettingMatch(SettingsScreen.NAVIGATION, "Arrow style", "Styl navigační šipky", "arrow styl odbočka chevron"),
    SettingMatch(SettingsScreen.DRIVING, "Map zoom while driving", "Přiblížení při jízdě", "zoom blíže dále kamera"),
    SettingMatch(SettingsScreen.DRIVING, "Closer view at motorway exits", "Detailní zobrazení sjezdů", "dálnice křižovatka"),
    SettingMatch(SettingsScreen.DRIVING, "Night mode in tunnels", "Noční režim v tunelech", "tunel dark tma"),
    SettingMatch(SettingsScreen.TRANSIT, "Nearby departures", "Odjezdy v okolí", "odjezdy vlak autobus tramvaj zastávky mhd"),
    SettingMatch(SettingsScreen.TRANSIT, "Walking side panel", "Boční panel při chůzi", "pěší semafory přechody"),
    SettingMatch(SettingsScreen.TRANSIT, "Learn my walking pace", "Učit se tempo chůze", "přestup walking tempo"),
    SettingMatch(SettingsScreen.CAMERAS, "Say when I'm over the speed limit", "Upozornění na překročení rychlosti", "rychlost limit audio"),
    SettingMatch(SettingsScreen.TRAFFIC, "Road ahead strip", "Přehled událostí na trase", "pás lajna lišta čára pruh"),
    SettingMatch(SettingsScreen.TRAFFIC, "Road ahead and map alerts", "Události na trase a upozornění", "semafory stopky přejezdy přechody hlášení"),
    SettingMatch(SettingsScreen.TRAFFIC, "License plate cameras", "Kamery čtoucí registrační značky", "spz anpr číslo"),
    SettingMatch(SettingsScreen.TRAFFIC, "Live cameras", "Živé kamery", "webkamery fotografie cctv"),
    SettingMatch(SettingsScreen.TRAFFIC, "Use Waze reports", "Hlášení Waze", "policie nehody uzavírky zácpy"),
    SettingMatch(SettingsScreen.TRAFFIC, "Rain radar", "Srážkový radar", "počasí radar déšť"),
    SettingMatch(SettingsScreen.APPEARANCE, "Settings icon colors", "Barvy ikon nastavení", "barevné monochromatické ikony akcent"),
    SettingMatch(SettingsScreen.APPEARANCE, "AMOLED black", "AMOLED černá", "oled černý tmavý true black dark"),
    SettingMatch(SettingsScreen.APPEARANCE, "Overall appearance", "Celkový vzhled", "expressive material tapeta wallpaper motiv"),
    SettingMatch(SettingsScreen.APPEARANCE, "Dark interface panels", "Barva tmavých panelů", "černá dark černé karty"),
    SettingMatch(SettingsScreen.APPEARANCE, "Light interface panels", "Barva světlých panelů", "bílá karty"),
    SettingMatch(SettingsScreen.APPEARANCE, "Control accent", "Barva ovládacích prvků", "akcent tlačítka accent"),
    SettingMatch(SettingsScreen.PLACES, "Solid search background", "Neprůhledné pozadí hledání", "search vyhledávací pole"),
    SettingMatch(SettingsScreen.PLACES, "Home & Work chips with live ETA", "Rychlé čipy Domů a Práce s časem", "domů práce home work eta dojezd čipy"),
    SettingMatch(SettingsScreen.PLACES, "Add shortcut", "Přidat zkratku", "launcher domov oblíbené shortcut"),
    SettingMatch(SettingsScreen.LANGUAGE, "Language", "Jazyk", "čeština english překlad", "Language"),
    SettingMatch(SettingsScreen.LANGUAGE, "Voice search in Czech", "Hlasové vyhledávání v češtině", "diktování mikrofon"),
    SettingMatch(SettingsScreen.LANGUAGE, "Distance units", "Jednotky vzdálenosti", "kilometry míle km mph"),
    SettingMatch(SettingsScreen.PRIVACY, "Prefer Mapbox", "Upřednostnit Mapbox", "poskytovatel mapy provider"),
    SettingMatch(SettingsScreen.PRIVACY, "Mapbox public token", "Veřejný token Mapbox", "api key klíč"),
    SettingMatch(SettingsScreen.PRIVACY, "Use Kite without Google", "Používat Kite bez Googlu", "soukromí privacy"),
    SettingMatch(SettingsScreen.PRIVACY, "Route providers", "Poskytovatelé tras", "engine osrm valhalla mapbox google engine routing"),
    SettingMatch(SettingsScreen.ABOUT, "Credits and data sources", "Poděkování a zdroje dat", "licence license zdroj gpl github"),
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
    var query by rememberSaveable { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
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
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
    )
    if (hasQuery) {
        SettingsGroup(kt("Search results", "Výsledky hledání")) {
            if (matches.isEmpty()) Text(kt("No settings found", "Žádná odpovídající nastavení"), Modifier.padding(16.dp),
                color = secondaryText)
            matches.forEachIndexed { index, result ->
                val item = menu.flatMap { it.second }.first { it.screen == result.screen }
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
        SettingsScreen.CONTENT, SettingsScreen.OFFLINE, SettingsScreen.PRIVACY, SettingsScreen.ABOUT -> scheme?.secondary
        SettingsScreen.TRANSIT, SettingsScreen.TRAFFIC, SettingsScreen.APPEARANCE -> scheme?.tertiary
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
