@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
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
    PRE_ROUTE_STUDIO("Pre-route card studio", "Studio karty před trasou"),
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
    val screen: SettingsScreen,
    val titleEn: String,
    val titleCs: String,
    val en: String,
    val cs: String,
    val icon: ImageVector,
    val fallback: Long,
) {
    val label: String get() = kt(titleEn, titleCs)
    val detail: String get() = kt(en, cs)
}

private val simpleMenu = listOf(
    MenuEntry(
        SettingsScreen.APPEARANCE,
        "Appearance", "Vzhled",
        "App theme, colors, font & map lighting", "Motiv aplikace, barvy, písmo a režim mapy",
        Icons.Filled.Palette, 0x2B5B7A,
    ),
    MenuEntry(
        SettingsScreen.LANGUAGE,
        "Language, units & voice", "Jazyk, jednotky a hlas",
        "Language, distance units & voice guidance", "Jazyk aplikace, jednotky vzdálenosti a hlas",
        Icons.Filled.Translate, 0x136C7C,
    ),
    MenuEntry(
        SettingsScreen.NAVIGATION,
        "Navigation", "Navigace",
        "Voice, speed alerts, tolls, parking & transit", "Hlas, rychlostní limity, mýto, parkování a MHD",
        Icons.Filled.Navigation, 0x16A34A,
    ),
    MenuEntry(
        SettingsScreen.OFFLINE,
        "Offline maps", "Offline mapy",
        "Download regions for offline use", "Stahování oblastí pro použití bez internetu",
        Icons.Filled.Download, 0x0284C7,
    ),
    MenuEntry(
        SettingsScreen.BACKUP,
        "Backup & restore", "Záloha a obnovení",
        "Export & import places, lists and routes", "Export a import míst, seznamů a tras",
        Icons.Filled.Backup, 0x7C3AED,
    ),
    MenuEntry(
        SettingsScreen.ABOUT,
        "About", "O aplikaci",
        "Version, credits & licenses", "Verze, poděkování a licence",
        Icons.Filled.Info, 0x526780,
    ),
)

private val menu = listOf(
    MenuEntry(
        SettingsScreen.MAP,
        "Map & appearance", "Mapa a vzhled",
        "Map style, colors, 3D, basemaps", "Vzhled mapy, barvy, 3D, podklady",
        Icons.Filled.Map, 0x2563EB,
    ),
    MenuEntry(
        SettingsScreen.CONTENT,
        "Map content & icons", "Obsah mapy a ikony",
        "Smart Google + OSM places, density, icon packs", "Chytrá místa Google + OSM, hustota, sady ikon",
        Icons.Filled.Layers, 0x0F766E,
    ),
    MenuEntry(
        SettingsScreen.NAVIGATION,
        "Navigation & routes", "Navigace a trasy",
        "Planning, voice, lanes, camera", "Plánování, hlas, jízdní pruhy, kamera",
        Icons.Filled.Navigation, 0x16A34A,
    ),
    MenuEntry(
        SettingsScreen.TRANSIT,
        "Public transport & walking", "Veřejná doprava a chůze",
        "Czech transit source, live vehicles, departures", "Zdroj dat ČR, živá vozidla, odjezdy",
        Icons.Filled.DirectionsTransit, 0x7251A1,
    ),
    MenuEntry(
        SettingsScreen.TRAFFIC,
        "Traffic & alerts", "Doprava a výstrahy",
        "Traffic, reports, speed cameras, Waze", "Provoz, hlášení, radary, Waze",
        Icons.Filled.WarningAmber, 0xD97706,
    ),
    MenuEntry(
        SettingsScreen.OFFLINE,
        "Offline maps", "Offline mapy",
        "Area downloads, storage", "Stahování oblastí, úložiště",
        Icons.Filled.Download, 0x0284C7,
    ),
    MenuEntry(
        SettingsScreen.ASSISTANT,
        "AI assistant", "AI asistent",
        "Models, summaries and trip planning", "Modely, shrnutí a plánování výletů",
        Icons.Filled.AutoAwesome, 0x9333EA,
    ),
    MenuEntry(
        SettingsScreen.APPEARANCE,
        "Design & personalization", "Design a personalizace",
        "Theme, colors, dock, card studios", "Motiv, barvy, spodní lišta, studia karet",
        Icons.Filled.Palette, 0xEC4899,
    ),
    MenuEntry(
        SettingsScreen.BACKUP,
        "Backup & restore", "Záloha a obnovení",
        "Export & import places, lists, routes and settings", "Export a import míst, seznamů, tras a nastavení",
        Icons.Filled.Backup, 0x7C3AED,
    ),
    MenuEntry(
        SettingsScreen.PRIVACY,
        "Data sources & advanced", "Zdroje dat a pokročilé",
        "Mapbox, route providers and privacy", "Mapbox, poskytovatelé tras a soukromí",
        Icons.Filled.Code, 0x475569,
    ),
)

private val menuByScreen by lazy { menu.associateBy { it.screen } }

private fun menuEntryFor(screen: SettingsScreen): MenuEntry = menuByScreen[screen] ?: when (screen) {
    SettingsScreen.CONTROLS -> MenuEntry(screen, screen.en, screen.cs, "Add, remove and drag map icons", "Přidat, odebrat a přesunout ikonky", Icons.Filled.DashboardCustomize, 0x0F766E)
    SettingsScreen.CONTENT -> MenuEntry(screen, screen.en, screen.cs, "Google & OSM places, density, icon packs", "Místa Google i OSM, hustota, sady ikon", Icons.Filled.Layers, 0x526780)
    SettingsScreen.ROUTING -> MenuEntry(screen, screen.en, screen.cs, "Vehicle, vignettes, tolls and route previews", "Vozidlo, dálniční známky, mýto a náhled trasy", Icons.Filled.Route, 0x117575)
    SettingsScreen.TRANSIT -> MenuEntry(screen, screen.en, screen.cs, "Walking guidance, departures and transfers", "Pěší navigace, odjezdy a přestupy", Icons.Filled.DirectionsTransit, 0x7251A1)
    SettingsScreen.CAMERAS -> MenuEntry(screen, screen.en, screen.cs, "Speed radars, live cameras and road ahead bar", "Radary, živé kamery a lišta událostí", Icons.Filled.Speed, 0xDC2626)
    SettingsScreen.PLACES -> MenuEntry(screen, screen.en, screen.cs, "Search engine, Home/Work, shortcuts & links", "Vyhledávač, Domů/Práce, zkratky a odkazy", Icons.Filled.Search, 0x117575)
    SettingsScreen.LANGUAGE -> MenuEntry(screen, screen.en, screen.cs, "App language, voice and units", "Jazyk aplikace, hlas a jednotky", Icons.Filled.Translate, 0x136C7C)
    SettingsScreen.ABOUT -> MenuEntry(screen, screen.en, screen.cs, "Version, diagnostics, credits and licenses", "Verze, diagnostika, poděkování a licence", Icons.Filled.Info, 0x526780)
    SettingsScreen.GUIDANCE_STYLE -> MenuEntry(screen, screen.en, screen.cs, "Guidance cards, turn arrows and lane arrows", "Navigační karty, šipky odbočení a pruhy", Icons.Filled.AutoAwesome, 0x117575)
    SettingsScreen.ROAD_AHEAD -> MenuEntry(screen, screen.en, screen.cs, "Events bar ahead, design, position and size", "Lišta událostí na trase, styl, poloha a velikost", Icons.Filled.ViewStream, 0x0F766E)
    SettingsScreen.PLACE_CARD_STUDIO -> MenuEntry(screen, screen.en, screen.cs, "Visual place card & photo layout studio", "Vizuální editor karty místa a fotek", Icons.Filled.ViewAgenda, 0x0F766E)
    SettingsScreen.PRE_ROUTE_STUDIO -> MenuEntry(screen, screen.en, screen.cs, "Pre-route card styles, metrics & live preview", "Styly karty před trasou, údaje a živý náhled", Icons.Filled.ViewAgenda, 0x16A34A)
    SettingsScreen.INTEGRATIONS -> MenuEntry(screen, screen.en, screen.cs, "Google Maps links and Quick Search Launcher", "Odkazy Google Map a Quick Search Launcher", Icons.Filled.Link, 0x2563EB)
    SettingsScreen.DIAGNOSTICS -> MenuEntry(screen, screen.en, screen.cs, "Diagnostics & service checks", "Diagnostika a kontrola služeb", Icons.Filled.BugReport, 0x64748B)
    SettingsScreen.DRIVING -> menuByScreen.getValue(SettingsScreen.NAVIGATION)
    else -> MenuEntry(screen, screen.en, screen.cs, screen.en, screen.cs, Icons.Filled.Settings, 0x526780)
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
    SettingMatch(SettingsScreen.MENU, "Simple mode", "Jednoduchý režim", "simple advanced pokročilý režim rozhraní nastavení"),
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
    SettingMatch(SettingsScreen.PRE_ROUTE_STUDIO, "Pre-route card studio", "Studio karty před trasou", "karta před trasou vela clean kompaktní styl preview alternativy kroky ink inkoust air vzdušný", "Pre-route card studio"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Lookahead distance", "Dosah lišty dopředu", "lookahead km vzdálenost lišta dálnice město auto", "Lookahead distance"),
    SettingMatch(SettingsScreen.NAVIGATION, "Fuel stations on my side only", "Benzínky jen na mojí straně cesty", "benzínky palivo strana dálnice směr fuel same side", "Fuel stations on my side only"),
    SettingMatch(SettingsScreen.NAVIGATION, "Stop badge style on map", "Styl štítků zastávek na mapě", "štítky zastávky benzínky pin karta cena preview", "Stop badge style on map"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Mapped warning signs", "Výstražné dopravní značky", "zvěř zvířata práce smyk zúžení děti zpomalovací práh", "Road ahead and map alerts"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Icons beside the line", "Ikony vedle čáry", "lišta road ahead události čísla"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Road ahead strip", "Lišta událostí před vámi", "ahead bar lišta události semafory radary"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Road ahead and map alerts", "Události na trase a upozornění", "semafory stopky dej přednost yield give way přejezdy přechody hlášení"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Give way signs", "Značky Dej přednost", "dej přednost give way yield stop stopky značka", "Road ahead and map alerts"),
    SettingMatch(SettingsScreen.ROAD_AHEAD, "Road ahead design", "Vzhled lišty událostí", "pás lajna karta"),
    SettingMatch(SettingsScreen.NAVIGATION, "Voice guidance", "Hlasová navigace", "hlas pokyny mluvení zvuk ztlumit voice"),
    SettingMatch(SettingsScreen.NAVIGATION, "Navigation controls layout", "Rozložení tlačítek v navigaci", "ikonky navigace tlačítka rychloměr vlevo vpravo prohodit zrcadlově swap controls"),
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
    SettingMatch(SettingsScreen.NAVIGATION, "Default navigation view", "Výchozí pohled při navigaci", "2d 3d předvolba zoom"),
    SettingMatch(SettingsScreen.NAVIGATION, "Navigation start animation", "Animace při spuštění navigace", "kamera zoom přiblížení přelet flyover"),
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
    SettingMatch(SettingsScreen.OFFLINE, "Offline maps", "Offline mapy", "stažení stáhnout stahování oblasti download region", ""),
    SettingMatch(SettingsScreen.ROUTING, "Vehicle & Vignettes", "Vozidlo a dálniční známky", "auto motorka dodávka karavan kamion dálniční známka mýto vignette", "Vehicle & Vignettes"),
    SettingMatch(SettingsScreen.ROUTING, "Default travel mode", "Výchozí způsob dopravy", "default auto kolo pěší", "Default travel mode"),
    SettingMatch(SettingsScreen.ROUTING, "Avoid tolls", "Vyhnout se mýtu", "platba poplatky známka"),
    SettingMatch(SettingsScreen.ROUTING, "Avoid highways", "Vyhnout se dálnicím", "dálnice motorways"),
    SettingMatch(SettingsScreen.ROUTING, "Offer a route without tolls", "Nabízet trasu bez mýta", "mýto dálnice alternativa"),
    SettingMatch(SettingsScreen.PRE_ROUTE_STUDIO, "Weather along the route", "Počasí na trase", "předpověď forecast déšť"),
    SettingMatch(SettingsScreen.ROUTING, "Prepare profile when guidance starts", "Přednačíst profil trasy", "výška stoupání elevation povrch"),
    SettingMatch(SettingsScreen.TRANSIT, "Transit data source", "Zdroj dat MHD", "zdroj dat pro česko oběhy obehy transitous poskytovatel mhd smart"),
    SettingMatch(SettingsScreen.TRANSIT, "Live refresh interval", "Interval obnovy živých poloh", "živá vozidla live vehicles gps poloha autobus vlak oběhy"),
    SettingMatch(SettingsScreen.TRANSIT, "Nearby departures", "Odjezdy v okolí", "odjezdy vlak autobus tramvaj zastávky mhd"),
    SettingMatch(SettingsScreen.TRANSIT, "Notify before my stop", "Hlídač výstupní zastávky", "upozornění zastávka mhd"),
    SettingMatch(SettingsScreen.TRANSIT, "Walking side panel", "Boční panel při chůzi", "pěší semafory přechody"),
    SettingMatch(SettingsScreen.TRANSIT, "Learn my walking pace", "Učit se tempo chůze", "přestup walking tempo"),
    SettingMatch(SettingsScreen.TRAFFIC, "Traffic jams provider", "Zdroj dopravních zácp", "datex ndic dopravniinfo waze live jams kolony zácpy provider zdroj", "Traffic jams provider"),
    SettingMatch(SettingsScreen.PRIVACY, "Valhalla server URL", "URL serveru Valhalla", "valhalla router routing engine osm server url", "Valhalla server URL"),
    SettingMatch(SettingsScreen.PRIVACY, "DATEX II feed URL", "URL DATEX II dopravního feedu", "datex ndic dopravniinfo feed url doprava", "DATEX II feed URL"),
    SettingMatch(SettingsScreen.TRAFFIC, "Traffic on the map", "Provoz na mapě", "kolony hustota doprava"),
    SettingMatch(SettingsScreen.TRAFFIC, "Live traffic on the route", "Aktuální provoz na trase", "zpoždění kolony"),
    SettingMatch(SettingsScreen.TRAFFIC, "Use Waze reports", "Hlášení Waze", "policie nehody uzavírky zácpy"),
    SettingMatch(SettingsScreen.TRAFFIC, "Rain radar", "Srážkový radar", "počasí radar déšť"),
    SettingMatch(SettingsScreen.TRAFFIC, "Police planes and helicopters", "Policejní letadla a vrtulníky", "vrtulník letadlo adsb"),
    SettingMatch(SettingsScreen.APPEARANCE, "App theme", "Barevný režim aplikace", "světlý tmavý dark light systém slunce", "App theme"),
    SettingMatch(SettingsScreen.APPEARANCE, "Reduced motion", "Omezit animace", "animace přechody otevírání zavírání motion", "Reduced motion"),
    SettingMatch(SettingsScreen.APPEARANCE, "Settings icon colors", "Barvy ikon nastavení", "barevné ikonky colorful monochromatické ikony akcent"),
    SettingMatch(SettingsScreen.DIAGNOSTICS, "Record debug trace & frame metrics", "Zaznamenávat události a plynulost snímků", "debug log trace fps jank testování záznamník diagnostika", "Diagnostics"),
    SettingMatch(SettingsScreen.DIAGNOSTICS, "Floating quick-capture pill", "Plovoucí tlačítko rychlého zachycení", "debug hud overlay bug zachytit zip", "Diagnostics"),
    SettingMatch(SettingsScreen.APPEARANCE, "Map button icon colors", "Barvy ikon na mapě", "mapové ikony tlačítka barevné akcent monochromatické ink inkoust air vzdušný"),
    SettingMatch(SettingsScreen.APPEARANCE, "Show Planning tab", "Zobrazit záložku Plánování", "plánování spodní lišta dock skrýt vypnout tab"),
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

internal fun searchSettings(query: String, simple: Boolean = false): List<SettingMatch> {
    val index = if (!simple) searchIndex else searchIndex.filter { entry ->
        entry.screen == SettingsScreen.MENU || simpleMenu.any { it.screen == entry.screen }
    }
    val terms = settingsWords(query)
    return if (terms.isEmpty()) index.take(4)
    else index.mapNotNull { entry -> entry.score(terms)?.let { entry to it } }
        .sortedByDescending { it.second }.map { it.first }.take(15)
}

internal val LocalSettingTarget = compositionLocalOf<String?> { null }

internal fun settingsTargetMatches(
    title: String,
    target: String,
    localize: (String) -> String = { it },
): Boolean {
    val foldedTitle = Place.fold(title)
    val foldedTarget = Place.fold(target)
    if (foldedTitle == foldedTarget) return true
    if (searchIndex.any { entry ->
            Place.fold(entry.target) == foldedTarget &&
                (foldedTitle == Place.fold(entry.cs) || foldedTitle == Place.fold(entry.en))
        }) return true
    return Place.fold(localize(title)) == Place.fold(localize(target))
}

@Composable
internal fun Modifier.settingsTarget(title: String): Modifier {
    val target = LocalSettingTarget.current ?: return this
    if (!settingsTargetMatches(title, target, ::localizeLabel)) return this
    val requester = remember { BringIntoViewRequester() }
    var pulsed by remember(target) { mutableStateOf(false) }
    LaunchedEffect(target) {
        delay(260)
        requester.bringIntoView()
        pulsed = true
        delay(1250)
        pulsed = false
    }
    val highlight by androidx.compose.animation.animateColorAsState(
        targetValue = if (pulsed) interfaceAccent.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = androidx.compose.animation.core.tween(320),
        label = "settingTargetHighlight",
    )
    return bringIntoViewRequester(requester).background(highlight, RoundedCornerShape(14.dp))
}

@Composable
internal fun SettingsMenu(open: (SettingsScreen, String?) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    androidx.activity.compose.BackHandler(enabled = query.isNotEmpty()) { query = "" }
    val focus = LocalFocusManager.current
    fun visit(screen: SettingsScreen, target: String? = null) {
        focus.clearFocus()
        if (screen == SettingsScreen.MENU) query = "" else open(screen, target)
    }
    val hasQuery = remember(query) { settingsWords(query).isNotEmpty() }
    val simple = AppSettings.simpleMode
    val expressive = isM3Expressive()
    val matches = remember(query, simple) { searchSettings(query, simple) }
    val dark = LocalDark.current
    val searchBg = if (expressive) {
        if (dark && interfaceSurface == Color.Black) Color.Black else MaterialTheme.colorScheme.surfaceContainerHigh
    } else interfaceSurface
    val searchBorder = if (expressive) {
        if (dark && interfaceSurface == Color.Black) Color.White.copy(alpha = 0.22f)
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.40f else 0.55f)
    } else Color.Transparent
    Box(
        Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(searchBg)
            .then(
                if (expressive) Modifier.border(0.9.dp, searchBorder, androidx.compose.foundation.shape.CircleShape)
                else Modifier
            ),
    ) {
        TextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            shape = androidx.compose.foundation.shape.CircleShape,
            placeholder = { Text(kt("Search settings", "Hledat v nastavení"), color = secondaryText, fontSize = KType.subheadline) },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = secondaryText) },
            trailingIcon = if (query.isNotEmpty()) ({ IconButton({ query = "" }) {
                Icon(Icons.Filled.Close, kt("Clear search", "Vymazat hledání"), tint = secondaryText)
            } }) else null,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = KType.subheadline),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                focusedTextColor = primaryText,
                unfocusedTextColor = primaryText,
                cursorColor = interfaceAccentText,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (hasQuery) {
        if (expressive) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (matches.isEmpty()) {
                    Text(kt("No settings found", "Žádná odpovídající nastavení"), Modifier.padding(16.dp), color = secondaryText)
                } else {
                    matches.forEach { result ->
                        val item = menuEntryFor(result.screen)
                        M3CategoryPillCard(
                            title = result.label,
                            subtitle = result.screen.title,
                            icon = item.icon,
                            colorHex = item.fallback,
                        ) { visit(result.screen, result.target.ifBlank { null }) }
                    }
                }
            }
        } else {
            SettingsGroup(kt("Search results", "Výsledky hledání")) {
                if (matches.isEmpty()) Text(kt("No settings found", "Žádná odpovídající nastavení"), Modifier.padding(16.dp),
                    color = secondaryText)
                matches.forEachIndexed { index, result ->
                    val item = menuEntryFor(result.screen)
                    if (index > 0) HorizontalDivider(Modifier.padding(start = 66.dp), color = secondaryText.copy(alpha = 0.10f))
                    SettingsMenuRow(item, result.label, result.screen.title) { visit(result.screen, result.target.ifBlank { null }) }
                }
            }
        }
        return
    }
    if (expressive) {
        M3SettingsHub(simple = simple, visit = ::visit)
        return
    }
    // Quick 1-tap switch into the new Android 17 / Material 3 Expressive experience from Classic/Glossy
    SettingsGroup {
        Row(
            Modifier
                .fillMaxWidth()
                .tap {
                    AppSettings.setOverallAppearance(InterfacePalette.EXPRESSIVE)
                    KiteDebugRecorder.record("M3", "switched_to_expressive_from_banner")
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(38.dp).clip(androidx.compose.foundation.shape.CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.AutoAwesome, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    kt("Try Material 3 Expressive (Android 17)", "Vyzkoušet Material 3 Expressive (Android 17)"),
                    fontSize = KType.subheadline,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                )
                Text(
                    kt("Snappy accordion settings, expanding bottom dock & colorful icons", "Rychlé otevírací sekce, plovoucí spodní lišta a barevné ikonky"),
                    fontSize = KType.caption,
                    color = secondaryText,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = interfaceAccentText)
        }
    }
    SettingsGroup {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(interfaceGround)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(
                    true to kt("Simple", "Jednoduché"),
                    false to kt("Advanced", "Pokročilé"),
                ).forEach { (isSimpleOption, label) ->
                    val active = simple == isSimpleOption
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(if (active) interfaceAccent else Color.Transparent)
                            .tap {
                                // Changing how many settings are visible must not reset preferences.
                                AppSettings.simpleMode = isSimpleOption
                            }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (isSimpleOption) Icons.Filled.AutoAwesome else Icons.Filled.Tune,
                            null,
                            tint = if (active) interfaceOnAccent else secondaryText,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            label,
                            fontSize = KType.subheadline,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) interfaceOnAccent else secondaryText,
                        )
                    }
                }
            }
        }
    }
    val groups = if (simple) listOf(
        kt("Everyday", "Běžné volby") to simpleMenu.take(3),
        kt("Maps & data", "Mapy a data") to simpleMenu.drop(3),
    ) else listOf(
        kt("Map & places", "Mapa a místa") to listOf(SettingsScreen.MAP, SettingsScreen.CONTENT,
            SettingsScreen.PLACES, SettingsScreen.OFFLINE).map(::menuEntryFor),
        kt("Getting around", "Na cestě") to listOf(SettingsScreen.NAVIGATION, SettingsScreen.TRANSIT,
            SettingsScreen.TRAFFIC).map(::menuEntryFor),
        kt("Application", "Aplikace") to listOf(SettingsScreen.APPEARANCE, SettingsScreen.LANGUAGE,
            SettingsScreen.ASSISTANT, SettingsScreen.PRIVACY, SettingsScreen.BACKUP, SettingsScreen.ABOUT).map(::menuEntryFor),
    )
    for ((heading, entries) in groups) {
        SettingsGroup(heading) {
            entries.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 68.dp), color = secondaryText.copy(alpha = 0.10f))
                SettingsMenuRow(item, item.label, item.detail) { visit(item.screen) }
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
    val resolvedOriginal = if (original == 0x0F766EL) 0x2B5B7AL else original
    return ink?.copy(alpha = if (mode == SettingsIconColors.MONOCHROME) 0.13f else 0.28f)
        ?.compositeOver(interfaceSurface) ?: Color(0xFF000000 or resolvedOriginal)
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
    Row(Modifier.fillMaxWidth().tap(open).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(42.dp).background(plate, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(item.icon, null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = KType.callout, fontWeight = FontWeight.SemiBold, color = primaryText)
            Text(subtitle, fontSize = KType.footnote, color = secondaryText)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
    }
}

@Composable
private fun M3SettingsHub(
    simple: Boolean,
    visit: (SettingsScreen, String?) -> Unit,
) {
    val s = AppSettings
    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        M3SegmentedPill(
            options = listOf(true, false),
            selected = simple,
            label = { isSimple -> if (isSimple) kt("Simple", "Jednoduché") else kt("Advanced", "Pokročilé") },
            onSelect = {
                s.simpleMode = it
                KiteDebugRecorder.record("M3", "settings_mode_switch", if (it) "simple" else "advanced")
            },
        )

        val primaryEntries: List<MenuEntry> = if (simple) {
            simpleMenu
        } else {
            listOf(
                SettingsScreen.APPEARANCE,
                SettingsScreen.MAP,
                SettingsScreen.CONTENT,
                SettingsScreen.NAVIGATION,
                SettingsScreen.TRANSIT,
                SettingsScreen.TRAFFIC,
                SettingsScreen.PLACES,
                SettingsScreen.OFFLINE,
                SettingsScreen.ASSISTANT,
                SettingsScreen.LANGUAGE,
                SettingsScreen.BACKUP,
                SettingsScreen.PRIVACY,
                SettingsScreen.ABOUT,
            ).map(::menuEntryFor)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            primaryEntries.forEach { entry ->
                M3CategoryPillCard(
                    title = entry.label,
                    subtitle = entry.detail,
                    icon = entry.icon,
                    colorHex = entry.fallback,
                    onClick = {
                        KiteDebugRecorder.record("M3", "open_category", entry.screen.name)
                        visit(entry.screen, null)
                    },
                )
            }
            if (!simple) {
                M3CategoryPillCard(
                    title = kt("Test diagnostics & capture", "Testovací diagnostika a záznamník"),
                    subtitle = kt("Frame metrics, UI/M3 trace, logcat & 1-tap ZIP", "Plynulost snímků, záznam UI/M3, logcat a 1-klik ZIP"),
                    icon = Icons.Filled.BugReport,
                    colorHex = 0x7C3AED,
                    badge = "DEBUG",
                    onClick = {
                        KiteDebugRecorder.record("M3", "open_category", "DIAGNOSTICS")
                        visit(SettingsScreen.DIAGNOSTICS, null)
                    },
                )
            }
        }

        // Quick-access collapsible section right on the root screen (like Device pairing / Backup in the reference video)
        M3AccordionGroup(
            key = "hub-quick-controls",
            title = kt("Quick controls", "Rychlé předvolby"),
            icon = Icons.Filled.Tune,
            colorHex = 0x0EA5E9,
            defaultExpanded = true,
        ) {
            ToggleRow(
                kt("Colorful settings icons", "Barevné ikonky nastavení"),
                Icons.Filled.ColorLens,
                0xEC4899,
                s.settingsIconColors == SettingsIconColors.COLORFUL,
                detail = kt("Vibrant color badges on every category and row", "Výrazné barevné odznaky u každé kategorie i položky"),
            ) { colorful ->
                s.settingsIconColors = if (colorful) SettingsIconColors.COLORFUL else SettingsIconColors.AUTOMATIC
                KiteDebugRecorder.record("M3", "colorful_icons_toggle", colorful.toString())
            }
            RowDivider()
            ToggleRow(
                kt("AMOLED black", "AMOLED černá"),
                Icons.Filled.DarkMode,
                0x334155,
                s.amoledDark,
                detail = kt("Pure black cards and backgrounds in dark mode", "Čistě černé karty a pozadí v tmavém režimu"),
            ) { s.amoledDark = it }
            RowDivider()
            ToggleRow(
                kt("Reduced motion", "Omezit animace"),
                Icons.Filled.Animation,
                0x6366F1,
                s.reducedMotion,
                detail = kt("Instant transitions without spring animations", "Okamžité přechody bez pružných animací"),
            ) { s.reducedMotion = it }
            RowDivider()
            ToggleRow(
                kt("Floating debug capture pill", "Plovoucí debug štítek"),
                Icons.Filled.BugReport,
                0x7C3AED,
                s.debugHudOverlay,
                detail = kt("1-tap bug & frame-time capture from any screen", "1-klik zachycení chyby a snímků z libovolné obrazovky"),
            ) { s.debugHudOverlay = it }
        }
    }
}
