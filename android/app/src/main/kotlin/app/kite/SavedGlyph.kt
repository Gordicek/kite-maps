package app.kite

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector

internal enum class SavedGlyph(val en: String, val cs: String, val vector: ImageVector) {
    BOOKMARK("Bookmark", "Záložka", Icons.Filled.Bookmark),
    FOLDER("Folder", "Složka", Icons.Filled.Folder),
    PLACE("Pin", "Špendlík", Icons.Filled.Place),
    STAR("Star", "Hvězda", Icons.Filled.Star),
    FAVORITE("Heart", "Srdce", Icons.Filled.Favorite),
    HOME("Home", "Domov", Icons.Filled.Home),
    WORK("Work", "Práce", Icons.Filled.Work),
    COFFEE("Café", "Kavárna", Icons.Filled.Coffee),
    RESTAURANT("Food", "Jídlo", Icons.Filled.Restaurant),
    LANDSCAPE("Mountains", "Hory", Icons.Filled.Landscape),
    WALK("Outdoors", "Venku", Icons.Filled.Hiking),
    BED("Stay", "Ubytování", Icons.Filled.Hotel),
    PARKING("Parking", "Parkování", Icons.Filled.LocalParking),
    FUEL("Fuel", "Čerpací stanice", Icons.Filled.LocalGasStation),
    CAMERA("Photos", "Fotky", Icons.Filled.PhotoCamera);

    val title get() = kt(en, cs)

    companion object {
        fun find(name: String?) = entries.firstOrNull { it.name == name }
    }
}
