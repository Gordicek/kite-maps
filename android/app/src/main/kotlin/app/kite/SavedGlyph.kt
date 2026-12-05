package app.kite

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector

/** Stable IDs preserve saved icons across backups and app updates. */
internal class SavedGlyph(
    val name: String,
    val en: String,
    val cs: String,
    val vector: ImageVector? = null,
    val codepoint: Int? = null,
) {
    val title get() = kt(en, cs)
    val symbol get() = codepoint?.let { String(Character.toChars(it)) }
    val searchText = app.kite.core.Place.fold("$en $cs ${name.removePrefix(BUNDLED_PREFIX).replace('_', ' ')}")

    companion object {
        val BOOKMARK = SavedGlyph("BOOKMARK", "Bookmark", "Záložka", Icons.Filled.Bookmark)
        val FOLDER = SavedGlyph("FOLDER", "Folder", "Složka", Icons.Filled.Folder)
        val PARKING = SavedGlyph("PARKING", "Parking", "Parkování", Icons.Filled.LocalParking)
        private val favourites = listOf(
            BOOKMARK, FOLDER,
            SavedGlyph("PLACE", "Pin", "Špendlík", Icons.Filled.Place),
            SavedGlyph("STAR", "Star", "Hvězda", Icons.Filled.Star),
            SavedGlyph("FAVORITE", "Heart", "Srdce", Icons.Filled.Favorite),
            SavedGlyph("HOME", "Home", "Domov", Icons.Filled.Home),
            SavedGlyph("WORK", "Work", "Práce", Icons.Filled.Work),
            SavedGlyph("COFFEE", "Café", "Kavárna", Icons.Filled.Coffee),
            SavedGlyph("RESTAURANT", "Food", "Jídlo", Icons.Filled.Restaurant),
            SavedGlyph("LANDSCAPE", "Mountains", "Hory", Icons.Filled.Landscape),
            SavedGlyph("WALK", "Outdoors", "Turistika", Icons.Filled.Hiking),
            SavedGlyph("BED", "Stay", "Ubytování", Icons.Filled.Hotel),
            PARKING,
            SavedGlyph("FUEL", "Fuel", "Čerpací stanice benzínka", Icons.Filled.LocalGasStation),
            SavedGlyph("CAMERA", "Photos", "Fotky", Icons.Filled.PhotoCamera),
        )
        private val czechLabels = mapOf(
            "directions_bike" to "Kolo", "directions_car" to "Auto", "train" to "Vlak",
            "directions_bus" to "Autobus", "tram" to "Tramvaj", "flight" to "Letadlo",
            "sailing" to "Plachetnice", "pool" to "Bazén", "water" to "Voda",
            "pets" to "Zvířata", "forest" to "Les", "park" to "Park strom", "beach_access" to "Pláž",
            "museum" to "Muzeum", "castle" to "Hrad zámek", "church" to "Kostel",
            "shopping_cart" to "Nákup obchod", "local_hospital" to "Nemocnice",
            "local_pharmacy" to "Lékárna", "school" to "Škola", "wc" to "Toaleta",
            "bakery_dining" to "Pekárna", "sports_esports" to "Hry", "skiing" to "Lyže",
            "downhill_skiing" to "Sjezdové lyžování", "fitness_center" to "Posilovna",
            "sports_soccer" to "Fotbal", "sports_tennis" to "Tenis", "campaign" to "Hlásit",
            "electric_car" to "Elektromobil", "ev_station" to "Nabíječka",
            "shopping_bag" to "Taška", "hotel" to "Hotel postel", "weekend" to "Pohovka",
            "favorite" to "Srdce oblíbené", "bookmark" to "Záložka", "phone" to "Telefon",
        )
        private const val BUNDLED_PREFIX = "material:"
        internal val typeface by lazy {
            runCatching { androidx.core.content.res.ResourcesCompat.getFont(KiteApp.app, R.font.material_icons) }.getOrNull()
        }
        private val bundled by lazy {
            runCatching {
                if (typeface == null) return@runCatching emptyList()
                KiteApp.app.assets.open("map-icons/material-icons.codepoints").bufferedReader().useLines { lines ->
                    lines.mapNotNull { line ->
                        val (key, hex) = line.trim().split(' ', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                        val codepoint = hex.trim().toIntOrNull(16)?.takeIf { it in 0xE000..0xF8FF } ?: return@mapNotNull null
                        val label = key.replace('_', ' ').replaceFirstChar { it.uppercase() }
                        SavedGlyph(BUNDLED_PREFIX + key, label, czechLabels[key] ?: label, codepoint = codepoint)
                    }.distinctBy(SavedGlyph::name).toList()
                }
            }.getOrDefault(emptyList())
        }
        private val bundledByName by lazy { bundled.associateBy(SavedGlyph::name) }
        val catalog by lazy { favourites + bundled.distinctBy(SavedGlyph::codepoint) }

        fun find(name: String?): SavedGlyph? =
            if (name?.startsWith(BUNDLED_PREFIX) == true) bundledByName[name] else favourites.firstOrNull { it.name == name }
    }
}
