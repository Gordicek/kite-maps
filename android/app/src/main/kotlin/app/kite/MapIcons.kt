package app.kite

import android.graphics.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import app.kite.core.FuelPrices
import app.kite.core.Place
import app.kite.core.TransitColors
import app.kite.core.TransitLeg.Vehicle
import app.kite.core.WazeAlert
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory

/** The images Kite's map layers draw: category pins, the red picked pin, the puck, route bubbles. */
object MapIcons {
    data class Kind(
        val name: String,
        val icon: ImageVector,
        val color: Int,
        val words: List<String>,
        val exactWords: List<String> = emptyList(),
    )

    private fun c(hex: Long, a: Float = 1f) =
        (((a * 255).toInt() and 0xFF) shl 24) or (hex.toInt() and 0xFFFFFF)

    val kinds = listOf(
        Kind("cat-charging", Icons.Filled.EvStation, c(0x0D9488), listOf("charging", "electric vehicle", "dobijeci", "nabijeci", "supercharger", "ionity", "wallbox")),
        Kind("cat-gas", Icons.Filled.LocalGasStation, c(0xDC5346), listOf("gas station", "fuel", "petrol", "cerpaci", "benzin", "tankovaci", "tankstelle", "pumpa", "service station", "truck stop"), listOf("gas", "lpg", "cng")),
        Kind("cat-auto-parts", Icons.Filled.CarRepair, c(0x4E6B8A), listOf("wrecking", "salvage", "junkyard", "autovrakoviste", "vrakoviste", "auto parts", "car parts", "autodily", "nahradni dily", "vrak", "autodemont")),
        Kind("cat-tire", Icons.Filled.TireRepair, c(0x4B6784), listOf("tire", "tyre", "pneuservis", "pneumatik")),
        Kind("cat-carwash", Icons.Filled.LocalCarWash, c(0x0284C7), listOf("car wash", "automycka", "mycka aut", "rucni myti", "detailing")),
        Kind("cat-repair", Icons.Filled.Build, c(0x47687D), listOf("car repair", "auto repair", "mechanic", "autoservis", "opravna", "servis aut", "auto glass", "autosklo", "body shop", "karosarna", "emise", "repair"), listOf("stk")),
        Kind("cat-car", Icons.Filled.DirectionsCar, c(0x3B629B), listOf("car dealer", "auto dealer", "used car", "autobazar", "autosalon", "car rental", "pujcovna aut", "autopujcovna", "prodej aut", "autoprodej")),
        Kind("cat-pharmacy", Icons.Filled.LocalPharmacy, c(0x0F8A6B), listOf("pharmacy", "apothecary", "lekarna", "apotheke")),
        Kind("cat-supermarket", Icons.Filled.LocalGroceryStore, c(0x2563EB), listOf("supermarket", "hypermarket", "grocery", "potraviny", "samoobsluha", "velkoobchod", "discount store", "diskont")),
        Kind("cat-bakery", Icons.Filled.BakeryDining, c(0xC26738), listOf("bakery", "pekarna", "pekarstvi", "pastry", "patisserie", "bagel", "donut", "koblih")),
        Kind("cat-dessert", Icons.Filled.Icecream, c(0xE05A7A), listOf("ice cream", "gelato", "dessert", "cukrarna", "zmrzlina", "candy", "chocolate", "cokoladovna", "sladkosti")),
        Kind("cat-coffee", Icons.Filled.LocalCafe, c(0xD97706), listOf("coffee", "cafe", "kavarna", "espresso", "tea house", "cajovna", "roastery", "prazirna")),
        Kind("cat-pizza", Icons.Filled.LocalPizza, c(0xE85D2A), listOf("pizza", "pizzerie", "pizzeria")),
        Kind("cat-fastfood", Icons.Filled.Fastfood, c(0xE85D2A), listOf("fast food", "rychle obcerstveni", "burger", "hamburger", "kebab", "gyros", "hot dog", "fried chicken", "sandwich", "bageterie", "takeaway", "takeout", "street food", "bistro")),
        Kind("cat-salon", Icons.Filled.ContentCut, c(0xAD568C), listOf("hair salon", "barber", "hairdresser", "kadernictvi", "holicstvi", "beauty salon", "nail salon", "kosmetik", "manikur", "pedikur")),
        Kind("cat-spa", Icons.Filled.Spa, c(0x8B5CA8), listOf("massage", "masaze", "wellness", "sauna", "solarium", "lazne"), listOf("spa")),
        Kind("cat-bar", Icons.Filled.SportsBar, c(0xB45309), listOf("hospoda", "pivnice", "vinarna", "brewery", "pivovar", "night club", "nightclub", "cocktail", "wine bar", "beer garden", "zahradka", "lounge", "tavern", "krcma", "klub", "herne"), listOf("bar", "pub")),
        Kind("cat-food", Icons.Filled.Restaurant, c(0xE8710A), listOf("restaurant", "restaurace", "jidelna", "obcerstveni", "sushi", "grill", "steak", "diner", "taco", "ramen", "noodle", "kitchen", "eatery", "brunch", "buffet", "canteen", "menza", "gastro", "vietnam", "indian", "chinese", "thai", "italian", "czech", "food")),
        Kind("cat-clothes", Icons.Filled.Checkroom, c(0x9B4D8A), listOf("clothing", "fashion", "shoe", "apparel", "boutique", "obleceni", "obuv", "moda", "textil", "second hand", "sportswear")),
        Kind("cat-diy", Icons.Filled.Handyman, c(0xA66D2E), listOf("hardware", "home improvement", "building materials", "stavebniny", "zelezarstvi", "hobby market", "naradi", "barvy laky", "garden center", "zahradnictvi"), listOf("diy")),
        Kind("cat-electronics", Icons.Filled.Devices, c(0x3D6EB5), listOf("electronics", "computer", "mobile phone", "cell phone", "elektro", "pocitac", "mobil", "telekom", "appliance", "spotrebic")),
        Kind("cat-furniture", Icons.Filled.Chair, c(0x7C6553), listOf("furniture", "home goods", "nabytek", "bytove doplnky", "interier", "kuchyne", "matrace", "lighting", "svitidla")),
        Kind("cat-book", Icons.Filled.MenuBook, c(0x7E57A6), listOf("bookstore", "book store", "book shop", "knihkupectvi", "antikvariat")),
        Kind("cat-stationery", Icons.Filled.Edit, c(0x6366B8), listOf("stationery", "paper store", "office supply", "papirnictvi", "tiskarna", "copy shop")),
        Kind("cat-florist", Icons.Filled.LocalFlorist, c(0xC95680), listOf("florist", "flower", "kvetinarstvi", "kvetiny")),
        Kind("cat-pet", Icons.Filled.Pets, c(0x2E8B7A), listOf("veterin", "pet store", "pet shop", "zverimex", "chovatel", "dog groom", "psi salon")),
        Kind("cat-laundry", Icons.Filled.LocalLaundryService, c(0x3E82A8), listOf("laundry", "laundromat", "dry clean", "pradelna", "cistirna")),
        Kind("cat-parcel", Icons.Filled.LocalShipping, c(0xB36B20), listOf("shipping", "mailing", "courier", "parcel", "locker", "zasilkovna", "balikovna", "alzabox", "z-box", "zbox", "ppl", "dpd", "gls", "dhl", "fedex", "vydejni misto", "vydejna", "logistics", "logistika", "doprava")),
        Kind("cat-post", Icons.Filled.LocalPostOffice, c(0xC07A18), listOf("post office", "posta", "ceska posta")),
        Kind("cat-atm", Icons.Filled.LocalAtm, c(0x3D7563), listOf("bankomat", "cash machine"), listOf("atm")),
        Kind("cat-bank", Icons.Filled.AccountBalance, c(0x4B637A), listOf("bank", "banka", "sporitelna", "credit union", "smenarna", "currency exchange", "finance")),
        Kind("cat-hospital", Icons.Filled.LocalHospital, c(0xD93025), listOf("hospital", "nemocnice", "emergency", "pohotovost", "urgent care")),
        Kind("cat-health", Icons.Filled.MedicalServices, c(0xDC3545), listOf("clinic", "doctor", "dentist", "medical", "ordinace", "klinika", "poliklinika", "zubar", "stomatolog", "lekar", "fyzioterap", "optician", "optika", "health", "zdravotn", "laborator")),
        Kind("cat-edu", Icons.Filled.School, c(0x00897B), listOf("school", "college", "university", "kindergarten", "nursery", "skola", "univerzita", "fakulta", "skolka", "gymnazium", "akademie", "autoskola", "driving school", "education", "vzdelav")),
        Kind("cat-library", Icons.Filled.LocalLibrary, c(0x4A6EA5), listOf("library", "knihovna")),
        Kind("cat-cinema", Icons.Filled.LocalMovies, c(0x8B3FD1), listOf("cinema", "movie theater", "kino", "multikino")),
        Kind("cat-theater", Icons.Filled.TheaterComedy, c(0x9334E6), listOf("theatre", "theater", "divadlo", "opera", "concert hall", "koncert", "filharmonie", "amfiteatr")),
        Kind("cat-mall", Icons.Filled.Storefront, c(0x3B82F6), listOf("shopping mall", "shopping center", "shopping centre", "department store", "nakupni centrum", "obchodni centrum", "obchodni dum", "nakupni galerie", "obchodni galerie", "retail park", "pasaz", "market", "trznice")),
        Kind("cat-castle", Icons.Filled.Castle, c(0x8C5A3C), listOf("castle", "chateau", "fortress", "palace", "hrad", "zamek", "tvrz", "zricenina", "historic", "pamatka", "monument", "memorial", "tourist attraction", "turisticka atrakce", "landmark")),
        Kind("cat-culture", Icons.Filled.Museum, c(0x7E3AF2), listOf("museum", "art gallery", "galerie umeni", "muzeum", "galerie", "exhibition", "vystav", "planetarium", "observatory", "hvezdarna", "cultural center", "kulturni dum")),
        Kind("cat-worship", Icons.Filled.Church, c(0x76579C), listOf("church", "cathedral", "chapel", "worship", "synagogue", "mosque", "temple", "kostel", "katedrala", "kaple", "bazilika", "klaster", "fara", "cemetery", "hrbitov")),
        Kind("cat-pool", Icons.Filled.Pool, c(0x0E84B5), listOf("swimming", "pool", "aquapark", "bazen", "koupaliste", "water park", "plaveck")),
        Kind("cat-gym", Icons.Filled.FitnessCenter, c(0xD46B08), listOf("fitness", "posilovna", "crossfit", "yoga", "pilates", "workout"), listOf("gym")),
        Kind("cat-sport", Icons.Filled.SportsSoccer, c(0xE06D00), listOf("stadium", "stadion", "sport", "tennis", "tenis", "golf", "bowling", "skating", "kluziste", "ski", "lyz", "climbing", "lezeck", "arena", "hala", "fotbal", "hokej", "squash", "badminton")),
        Kind("cat-play", Icons.Filled.ChildCare, c(0xC97A18), listOf("playground", "detske hriste", "hriste", "herne pro deti", "amusement", "zabavni")),
        Kind("cat-lookout", Icons.Filled.Landscape, c(0x2E7D4F), listOf("viewpoint", "lookout", "observation tower", "vyhlidka", "rozhledna", "mountain", "peak", "vrchol", "nature reserve", "prirodni")),
        Kind("cat-camp", Icons.Filled.Cabin, c(0x4F7D3C), listOf("camp", "kemp", "autokemp", "caravan", "rv park", "chata", "chalupa", "cottage")),
        Kind("cat-park", Icons.Filled.Park, c(0x188038), listOf("park", "garden", "zahrada", "arboretum", "botanical", "lesopark", "trail", "beach", "plaz", "forest", "lake", "jezero", "rybnik"), listOf("zoo")),
        Kind("cat-hotel", Icons.Filled.Hotel, c(0xC2185B), listOf("hotel", "motel", "hostel", "inn", "lodging", "resort", "penzion", "guest house", "guesthouse", "ubytovani", "apartman", "bed and breakfast", "b&b")),
        Kind("cat-parking", Icons.Filled.LocalParking, c(0x1A73E8), listOf("parking", "garage", "car park", "parkoviste", "parkovaci", "garaz", "odpocivadlo", "rest stop", "rest area")),
        Kind("cat-bike", Icons.Filled.PedalBike, c(0x168A68), listOf("bicycle", "bike", "cyklo", "kola")),
        Kind("cat-restroom", Icons.Filled.Wc, c(0x636BB8), listOf("restroom", "toilets", "toalety", "zachod"), listOf("wc")),
        Kind("cat-water", Icons.Filled.WaterDrop, c(0x1E88B8), listOf("drinking water", "pitko", "water fountain", "studanka", "pramen", "pitna voda")),
        Kind("cat-police", Icons.Filled.LocalPolice, c(0x2C5AA0), listOf("police", "policie", "straznici")),
        Kind("cat-fire", Icons.Filled.LocalFireDepartment, c(0xC8322B), listOf("fire station", "hasici", "hasicsk")),
        Kind("cat-airport", Icons.Filled.Flight, c(0x395FA3), listOf("airport", "letiste", "heliport", "aeroklub")),
        Kind("cat-train", Icons.Filled.Train, c(0x12859E), listOf("train", "railway", "rail station", "nadrazi", "zeleznicni", "vlak")),
        Kind("cat-bus", Icons.Filled.DirectionsBus, c(0x12859E), listOf("bus stop", "bus station", "autobus")),
        Kind("cat-transit", Icons.Filled.Tram, c(0x12859E), listOf("tram", "subway", "metro", "station", "zastavka", "transit", "ferry", "privoz", "taxi")),
        Kind("cat-shop", Icons.Filled.ShoppingBag, c(0x4F7AE8), listOf("drugstore", "drogerie", "store", "shop", "obchod", "prodejna", "boutique", "gift", "darky", "toy", "hracky", "jewelry", "zlatnictvi", "klenot", "tobacco", "trafika", "liquor", "alkohol", "convenience", "smisene", "vecerka", "bazarek", "zastavarna", "outlet", "wholesale", "prodej", "vydej"), listOf("dm")),
        Kind("cat-civic", Icons.Filled.Business, c(0x5B6B7C), listOf("town hall", "city hall", "municipality", "courthouse", "government", "embassy", "urad", "radnice", "magistrat", "soud", "pojistovna", "insurance", "real estate", "realitni", "law firm", "advokat", "notar", "accounting", "ucetni", "travel agency", "cestovni", "office", "kancelar", "company", "firma", "service", "sluzby", "agency", "agentura", "studio", "warehouse", "sklad", "factory", "tovarna", "vyroba", "printing", "plumber", "electrician", "locksmith", "zamecnictvi")),
    )

    private val kindsByName by lazy { kinds.associateBy { it.name } }

    private val nameExactHints: List<Pair<String, List<String>>> = listOf(
        "cat-gas" to listOf("mol", "omv", "bp", "shell", "orlen", "benzina"),
    )

    private val nameHints: List<Pair<String, List<String>>> = listOf(
        "cat-gas" to listOf("orlen", "benzina", "eurooil", "tank ono", "robin oil", "slovnaft", "pap oil", "cerpaci stanice", "benzinka"),
        "cat-auto-parts" to listOf("autovrakoviste", "vrakoviste", "autodily", "nahradni dily"),
        "cat-tire" to listOf("pneuservis"),
        "cat-carwash" to listOf("automycka"),
        "cat-repair" to listOf("autoservis", "stanice technicke"),
        "cat-car" to listOf("autobazar", "autosalon"),
        "cat-pharmacy" to listOf("lekarna", "dr.max", "dr max", "benu"),
        "cat-supermarket" to listOf("kaufland", "lidl", "billa", "albert", "penny market", "tesco", "globus", "norma", "coop", "hruska", "zabka", "makro", "potraviny"),
        "cat-bakery" to listOf("pekarna", "pekarstvi"),
        "cat-dessert" to listOf("cukrarna", "zmrzlina"),
        "cat-coffee" to listOf("kavarna", "starbucks", "costa coffee", "crosscafe", "tchibo", "cafe"),
        "cat-pizza" to listOf("pizzerie", "pizzeria"),
        "cat-fastfood" to listOf("mcdonald", "kfc", "burger king", "bageterie", "kebab"),
        "cat-bar" to listOf("hospoda", "pivnice", "vinarna", "pivovar"),
        "cat-food" to listOf("restaurace", "jidelna", "bistro"),
        "cat-salon" to listOf("kadernictvi", "barber", "holicstvi"),
        "cat-parcel" to listOf("alzabox", "z-box", "zbox", "zasilkovna", "balikovna"),
        "cat-post" to listOf("ceska posta"),
        "cat-atm" to listOf("bankomat"),
        "cat-bank" to listOf("ceska sporitelna", "csob", "komercni banka", "raiffeisen", "moneta", "air bank", "fio banka", "unicredit"),
        "cat-hospital" to listOf("nemocnice"),
        "cat-health" to listOf("poliklinika", "ordinace", "zubni"),
        "cat-castle" to listOf("zamek ", "hrad ", "zricenina"),
        "cat-culture" to listOf("muzeum"),
        "cat-cinema" to listOf("cinestar", "cinema city", "kino "),
        "cat-theater" to listOf("divadlo"),
        "cat-worship" to listOf("kostel ", "katedrala", "kaple "),
        "cat-hotel" to listOf("penzion", "hotel", "hostel"),
        "cat-pool" to listOf("aquapark", "koupaliste", "plavecky bazen"),
        "cat-gym" to listOf("fitness", "posilovna"),
        "cat-library" to listOf("knihovna"),
        "cat-edu" to listOf("univerzita", "gymnazium", "zakladni skola", "stredni skola", "materska skola", "autoskola"),
        "cat-florist" to listOf("kvetinarstvi"),
        "cat-pet" to listOf("veterin", "zverimex"),
        "cat-diy" to listOf("stavebniny", "hornbach", "bauhaus", "mountfield", "zelezarstvi"),
        "cat-electronics" to listOf("datart", "alza.cz", "elektro"),
        "cat-furniture" to listOf("ikea", "jysk", "asko", "sconto", "mobelix", "nabytek"),
        "cat-police" to listOf("policie"),
        "cat-fire" to listOf("hasici"),
        "cat-parking" to listOf("parkoviste", "odpocivadlo"),
        "cat-train" to listOf("nadrazi"),
    )

    private fun containsWholeWord(text: String, word: String): Boolean {
        if (text.isEmpty() || word.isEmpty()) return false
        var from = 0
        while (true) {
            val idx = text.indexOf(word, from)
            if (idx < 0) return false
            val beforeOk = idx == 0 || !text[idx - 1].isLetterOrDigit()
            val after = idx + word.length
            val afterOk = after == text.length || !text[after].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            from = idx + 1
        }
    }

    private fun Kind.matches(text: String): Boolean =
        words.any { text.contains(it) } || exactWords.any { containsWholeWord(text, it) }

    fun iconName(p: Place): String {
        if (FuelPrices.isEvCharger(p)) return "cat-charging"
        if (p.fuelStation || p.fuelPrice != null) return "cat-gas"
        val cat = Place.fold(p.category.orEmpty()).replace('_', ' ').trim()
        if (("parking" in cat || "parkoviste" in cat) && ("bicycle" in cat || "bike" in cat || "kol" in cat)) {
            return "cat-bike"
        }
        val catMatch = if (cat.isNotEmpty()) kinds.firstOrNull { it.matches(cat) }?.name else null
        if (catMatch != null && catMatch != "cat-shop" && catMatch != "cat-civic") return catMatch
        val foldedName = Place.fold(p.name).replace('_', ' ')
        val hinted = nameExactHints.firstOrNull { (_, terms) -> terms.any { containsWholeWord(foldedName, it) } }?.first
            ?: nameHints.firstOrNull { (_, terms) -> terms.any { foldedName.contains(it) } }?.first
        return hinted ?: catMatch ?: "cat-default"
    }

    fun ambientName(place: Place): String = "poi-" + iconName(place).removePrefix("cat-")

    fun categoryTint(place: Place): String {
        val color = kindsByName[iconName(place)]?.color ?: c(0x5F6F82)
        return String.format(java.util.Locale.ROOT, "#%06X", color and 0xFFFFFF)
    }

    /** Category-tinted label ink matching Vela Maps: deep saturated tone in day, lifted pastel in night. */
    fun labelColor(place: Place, dark: Boolean): String {
        val base = kindsByName[iconName(place)]?.color ?: c(0x5F6F82)
        val tinted = if (dark) mixColor(base, Color.WHITE, 0.48f) else shadeColor(base, 0.72f)
        return String.format(java.util.Locale.ROOT, "#%06X", tinted and 0xFFFFFF)
    }

    fun searchName(place: Place): String {
        val category = Place.fold(place.category.orEmpty()).replace(' ', '_')
        val outdoor = app.kite.core.OutdoorData.kind(place.category.orEmpty()) ?: category
        return OpenMapStyle.detailIcons[outdoor]?.let { "search-open-$it" } ?: "search-${iconName(place)}"
    }

    private val osmIcons = mapOf(
        "water" to (Icons.Filled.WaterDrop to 0x1E88B8), "parking" to (Icons.Filled.LocalParking to 0x1A73E8),
        "toilets" to (Icons.Filled.Wc to 0x636BB8), "bike" to (Icons.Filled.PedalBike to 0x168A68),
        "bike-repair" to (Icons.Filled.Build to 0x168A68), "outdoors" to (Icons.Filled.Park to 0x188038),
        "bench" to (Icons.Filled.EventSeat to 0x795837), "viewpoint" to (Icons.Filled.Landscape to 0x2E7D4F),
        "shelter" to (Icons.Filled.Roofing to 0x795837), "picnic" to (Icons.Filled.OutdoorGrill to 0x795837),
        "camp" to (Icons.Filled.Cabin to 0x4F7D3C), "food" to (Icons.Filled.Restaurant to 0xE8710A),
        "coffee" to (Icons.Filled.LocalCafe to 0xD97706), "bakery" to (Icons.Filled.BakeryDining to 0xC26738),
        "fastfood" to (Icons.Filled.Fastfood to 0xE85D2A), "bar" to (Icons.Filled.SportsBar to 0xB45309),
        "dessert" to (Icons.Filled.Icecream to 0xE05A7A),
        "shop" to (Icons.Filled.ShoppingBag to 0x4F7AE8), "supermarket" to (Icons.Filled.LocalGroceryStore to 0x2563EB),
        "mall" to (Icons.Filled.Storefront to 0x3B82F6), "clothes" to (Icons.Filled.Checkroom to 0x9B4D8A),
        "diy" to (Icons.Filled.Handyman to 0xA66D2E), "electronics" to (Icons.Filled.Devices to 0x3D6EB5),
        "furniture" to (Icons.Filled.Chair to 0x7C6553), "book" to (Icons.Filled.MenuBook to 0x7E57A6),
        "stationery" to (Icons.Filled.Edit to 0x6366B8),
        "car" to (Icons.Filled.DirectionsCar to 0x3B629B), "repair" to (Icons.Filled.Build to 0x47687D),
        "carwash" to (Icons.Filled.LocalCarWash to 0x0284C7), "salon" to (Icons.Filled.ContentCut to 0xAD568C),
        "pet" to (Icons.Filled.Pets to 0x2E8B7A), "florist" to (Icons.Filled.LocalFlorist to 0xC95680),
        "laundry" to (Icons.Filled.LocalLaundryService to 0x3E82A8), "parcel" to (Icons.Filled.LocalShipping to 0xB36B20),
        "fuel" to (Icons.Filled.LocalGasStation to 0xDC5346),
        "charging" to (Icons.Filled.EvStation to 0x0D9488), "medical" to (Icons.Filled.MedicalServices to 0xDC3545),
        "pharmacy" to (Icons.Filled.LocalPharmacy to 0x0F8A6B), "health" to (Icons.Filled.LocalHospital to 0xD93025),
        "transit" to (Icons.Filled.Tram to 0x12859E), "bus" to (Icons.Filled.DirectionsBus to 0x12859E),
        "train" to (Icons.Filled.Train to 0x12859E),
        "culture" to (Icons.Filled.Museum to 0x7E3AF2), "cinema" to (Icons.Filled.LocalMovies to 0x8B3FD1),
        "theater" to (Icons.Filled.TheaterComedy to 0x9334E6), "castle" to (Icons.Filled.Castle to 0x8C5A3C),
        "worship" to (Icons.Filled.Church to 0x76579C), "pool" to (Icons.Filled.Pool to 0x0E84B5),
        "gym" to (Icons.Filled.FitnessCenter to 0xD46B08), "sport" to (Icons.Filled.SportsSoccer to 0xE06D00),
        "library" to (Icons.Filled.LocalLibrary to 0x4A6EA5),
        "education" to (Icons.Filled.School to 0x00897B), "playground" to (Icons.Filled.ChildCare to 0xC97A18),
        "fire" to (Icons.Filled.LocalFireDepartment to 0xC8322B), "police" to (Icons.Filled.LocalPolice to 0x2C5AA0),
        "post" to (Icons.Filled.LocalPostOffice to 0xC07A18), "civic" to (Icons.Filled.Business to 0x5B6B7C),
        "recycling" to (Icons.Filled.Recycling to 0x14694B),
        "waste" to (Icons.Filled.DeleteOutline to 0x476267), "bank" to (Icons.Filled.AccountBalance to 0x4B637A),
        "atm" to (Icons.Filled.LocalAtm to 0x3D7563),
        "fountain" to (Icons.Filled.Water to 0x1E88B8), "hotel" to (Icons.Filled.Hotel to 0xC2185B),
        "more" to (Icons.Filled.FiberManualRecord to 0x5F6F82),
    )

    /** Kite Standard teardrop POI marker adapted from Vela's PoiIcons proportions (GPL-3.0), rendering crisp category vectors directly. */
    private fun velaPlace(icon: ImageVector, tint: Int, size: Float, search: Boolean, satellite: Boolean = false): Bitmap =
        image(size, size * (if (search) 79f / 86f else 0.92f)) { canvas ->
            val center = size / 2
            val y = center * (if (search) 79f / 86f else 0.92f)
            val tip = y * 2 - size * (if (search) 4f / 86f else 0.04f)
            val body = size * 0.36f
            val sine = (body / (tip - y)).coerceAtMost(0.985f)
            val tangent = kotlin.math.sqrt(1f - sine * sine)
            val backing = Path().apply {
                addCircle(center, y, body, Path.Direction.CW)
                op(Path().apply {
                    moveTo(center - body * tangent, y + body * sine)
                    lineTo(center, tip)
                    lineTo(center + body * tangent, y + body * sine)
                    close()
                }, Path.Op.UNION)
            }
            canvas.save()
            canvas.translate(0f, size * 0.02f)
            canvas.drawPath(backing, paint(0x40000000).apply {
                maskFilter = BlurMaskFilter(size * 0.05f, BlurMaskFilter.Blur.NORMAL)
            })
            canvas.restore()
            canvas.drawPath(backing, paint(if (satellite) Color.WHITE else Color.WHITE))
            canvas.drawCircle(center, y, size * 0.304f, paint(if (search) c(0xDB4437) else tint))
            val halfGlyph = if (icon == Icons.Filled.FiberManualRecord) size * 0.11f else size * 0.195f
            drawIcon(canvas, icon, RectF(center - halfGlyph, y - halfGlyph, center + halfGlyph, y + halfGlyph), Color.WHITE)
        }

    private fun mixColor(base: Int, overlay: Int, overlayRatio: Float): Int {
        val t = overlayRatio.coerceIn(0f, 1f)
        val r = (Color.red(base) * (1f - t) + Color.red(overlay) * t).toInt().coerceIn(0, 255)
        val g = (Color.green(base) * (1f - t) + Color.green(overlay) * t).toInt().coerceIn(0, 255)
        val b = (Color.blue(base) * (1f - t) + Color.blue(overlay) * t).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun shadeColor(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private val plates = mutableMapOf<MarkerTheme, Bitmap>()
    private fun drawThemePlate(canvas: Canvas, icon: ImageVector, tint: Int, size: Float, emphasized: Boolean = false,
        theme: MarkerTheme = AppSettings.markerTheme): Boolean {
        if (theme == MarkerTheme.M3_TONAL) {
            val pad = size * 0.09f
            val shape = RectF(pad, pad, size - pad, size - pad)
            val corner = size * 0.30f
            // Soft M3 elevation shadow
            canvas.save()
            canvas.translate(0f, size * 0.03f)
            canvas.drawRoundRect(shape, corner, corner, paint(c(0x0B1220, 0.24f)).apply {
                maskFilter = android.graphics.BlurMaskFilter(size * 0.055f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            })
            canvas.restore()
            val container = if (emphasized) tint else mixColor(Color.WHITE, tint, 0.16f)
            val border = if (emphasized) Color.WHITE else mixColor(Color.WHITE, tint, 0.48f)
            val glyphColor = if (emphasized) Color.WHITE else shadeColor(tint, 0.70f)
            canvas.drawRoundRect(shape, corner, corner, paint(container))
            canvas.drawRoundRect(shape, corner, corner, paint(border, Paint.Style.STROKE, size * 0.055f))
            val dot = icon == Icons.Filled.FiberManualRecord
            val halfGlyph = size * if (dot) 0.14f else 0.255f
            val center = size / 2f
            drawIcon(canvas, icon, RectF(center - halfGlyph, center - halfGlyph, center + halfGlyph, center + halfGlyph), glyphColor)
            return true
        }
        if (theme == MarkerTheme.MINIMAL) {
            val center = size / 2f
            val radius = size * 0.41f
            canvas.save()
            canvas.translate(0f, size * 0.025f)
            canvas.drawCircle(center, center, radius, paint(c(0x0B1220, 0.22f)).apply {
                maskFilter = android.graphics.BlurMaskFilter(size * 0.045f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            })
            canvas.restore()
            canvas.drawCircle(center, center, radius, paint(tint))
            canvas.drawCircle(center, center, radius, paint(Color.WHITE, Paint.Style.STROKE, size * 0.058f))
            val dot = icon == Icons.Filled.FiberManualRecord
            val halfGlyph = size * if (dot) 0.135f else 0.24f
            drawIcon(canvas, icon, RectF(center - halfGlyph, center - halfGlyph, center + halfGlyph, center + halfGlyph), Color.WHITE)
            return true
        }
        if (theme == MarkerTheme.MODERN) {
            val pad = size * 0.095f
            val shape = RectF(pad, pad, size - pad, size - pad)
            val corner = size * 0.34f
            // Multi-layer soft elevation shadow
            canvas.save()
            canvas.translate(0f, size * 0.035f)
            canvas.drawRoundRect(shape, corner, corner, paint(c(0x09111E, 0.28f)).apply {
                maskFilter = android.graphics.BlurMaskFilter(size * 0.065f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            })
            canvas.restore()
            val topTint = mixColor(tint, Color.WHITE, if (emphasized) 0.16f else 0.12f)
            val bottomTint = shadeColor(tint, if (emphasized) 0.84f else 0.88f)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, shape.top, 0f, shape.bottom, topTint, bottomTint, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(shape, corner, corner, fillPaint)
            // Subtle luminous inner highlight rim
            val inset = size * 0.036f
            val inner = RectF(shape.left + inset, shape.top + inset, shape.right - inset, shape.bottom - inset)
            canvas.drawRoundRect(inner, (corner - inset).coerceAtLeast(2f), (corner - inset).coerceAtLeast(2f),
                paint(Color.argb(115, 255, 255, 255), Paint.Style.STROKE, size * 0.032f))
            // Crisp outer frame
            canvas.drawRoundRect(shape, corner, corner, paint(Color.WHITE, Paint.Style.STROKE, size * 0.056f))
            val dot = icon == Icons.Filled.FiberManualRecord
            val halfGlyph = size * if (dot) 0.135f else 0.25f
            val center = size / 2f
            drawIcon(canvas, icon, RectF(center - halfGlyph, center - halfGlyph, center + halfGlyph, center + halfGlyph), Color.WHITE)
            return true
        }
        if (theme.assetPack != null) {
            val center = size / 2f
            val radius = size * 0.43f
            val shape = RectF(center - radius, center - radius, center + radius, center + radius)
            val rounding = if (theme == MarkerTheme.LUCIDE) size * 0.27f else radius
            canvas.drawRoundRect(shape, rounding, rounding, paint(tint))
            canvas.drawRoundRect(shape, rounding, rounding, paint(Color.WHITE, Paint.Style.STROKE, size * 0.057f))
            val halfGlyph = size * if (theme == MarkerTheme.LUCIDE) 0.29f else 0.33f
            val area = RectF(center - halfGlyph, center - halfGlyph, center + halfGlyph, center + halfGlyph)
            if (!MapGlyphs.draw(theme, canvas, icon.name, area, Color.WHITE)) drawIcon(canvas, icon, area, Color.WHITE)
            return true
        }
        val resource = theme.resource ?: return false
        val plate = plates.getOrPut(theme) { BitmapFactory.decodeResource(KiteApp.app.resources, resource) }
        val pad = size * 0.045f
        val center = size / 2f
        canvas.drawBitmap(plate, null, RectF(pad, pad, size - pad, size - pad), Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.drawCircle(center, center, size * 0.32f, paint(tint).apply { alpha = 105 })
        val glyph = size * if (icon == Icons.Filled.FiberManualRecord) 0.125f else 0.225f
        drawIcon(canvas, icon, RectF(center - glyph, center - glyph, center + glyph, center + glyph), Color.WHITE)
        return true
    }

    private fun placeBadge(icon: ImageVector, tint: Int, search: Boolean): Bitmap {
        if (AppSettings.markerTheme == MarkerTheme.VELA) return velaPlace(icon, tint, if (search) 49f else 51f, search)
        return image(44f, 44f) { cv ->
            if (drawThemePlate(cv, icon, tint, 44f, emphasized = search)) return@image
            // Redesigned Kite Classic: crisp tonal gradient in pure category hue + soft blur shadow + clean rim.
            val topColor = mixColor(tint, Color.WHITE, 0.14f)
            val bottomColor = shadeColor(tint, 0.78f)
            if (search) {
                val marker = Path().apply {
                    moveTo(22f, 42f)
                    cubicTo(19.2f, 38.1f, 17.5f, 35.5f, 13.9f, 34f)
                    arcTo(RectF(3.5f, 2.5f, 40.5f, 36.8f), 115f, 310f, false)
                    cubicTo(26.5f, 35.5f, 24.8f, 38.1f, 22f, 42f)
                    close()
                }
                cv.save()
                cv.translate(0f, 1.4f)
                cv.drawPath(marker, paint(c(0x0B1220, 0.34f)).apply {
                    maskFilter = android.graphics.BlurMaskFilter(2.2f, android.graphics.BlurMaskFilter.Blur.NORMAL)
                })
                cv.restore()
                val body = paint(tint).apply {
                    shader = LinearGradient(0f, 2.5f, 0f, 40f, intArrayOf(topColor, tint, bottomColor), null, Shader.TileMode.CLAMP)
                }
                cv.drawPath(marker, body)
                cv.drawPath(marker, paint(Color.WHITE, Paint.Style.STROKE, 2.1f))
                drawIcon(cv, icon, RectF(12.2f, 9.8f, 31.8f, 29.4f), Color.WHITE)
                return@image
            }
            val shape = RectF(4.5f, 4.5f, 39.5f, 39.5f)
            val corner = 12f
            cv.save()
            cv.translate(0f, 1.5f)
            cv.drawRoundRect(shape, corner, corner, paint(c(0x0B1220, 0.30f)).apply {
                maskFilter = android.graphics.BlurMaskFilter(2.1f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            })
            cv.restore()
            val body = paint(tint).apply {
                shader = LinearGradient(0f, 4.5f, 0f, 39.5f, intArrayOf(topColor, tint, bottomColor), null, Shader.TileMode.CLAMP)
            }
            cv.drawRoundRect(shape, corner, corner, body)
            // Subtle specular inner ring
            val inner = RectF(6.2f, 6.2f, 37.8f, 37.8f)
            cv.drawRoundRect(inner, corner - 1.5f, corner - 1.5f, paint(c(0xFFFFFF, 0.24f), Paint.Style.STROKE, 1.0f))
            cv.drawRoundRect(shape, corner, corner, paint(Color.WHITE, Paint.Style.STROKE, 2.1f))
            drawIcon(cv, icon, RectF(11.8f, 11.8f, 32.2f, 32.2f), Color.WHITE)
        }
    }

    private val density get() = KiteApp.app.resources.displayMetrics.density

    /** Supersampling factor for high-detail map callout & result badges (2x = 4x pixels for crisp text). */
    const val BADGE_SUPERSAMPLE = 2f

    /** A bitmap [w] x [h] dp, drawn in dp units, at the screen's density. */
    private fun image(w: Float, h: Float, draw: (Canvas) -> Unit): Bitmap {
        val d = density
        val b = Bitmap.createBitmap((w * d).toInt().coerceAtLeast(1), (h * d).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        b.density = KiteApp.app.resources.displayMetrics.densityDpi
        val cv = Canvas(b)
        cv.scale(d, d)
        draw(cv)
        return b
    }

    /** A 2x HiDPI supersampled bitmap [w] x [h] dp so callouts and price pills stay razor-sharp on tilted 3D maps. */
    private fun imageHiRes(w: Float, h: Float, supersample: Float = BADGE_SUPERSAMPLE, draw: (Canvas) -> Unit): Bitmap {
        val d = density * supersample
        val b = Bitmap.createBitmap((w * d).toInt().coerceAtLeast(1), (h * d).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        b.density = (KiteApp.app.resources.displayMetrics.densityDpi * supersample).toInt().coerceAtLeast(160)
        val cv = Canvas(b)
        cv.scale(d, d)
        draw(cv)
        return b
    }

    private fun paint(color: Int, style: Paint.Style = Paint.Style.FILL, width: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; this.style = style; strokeWidth = width; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }

    /** Draws a Material icon (24-unit art) filling [r]. */
    private fun drawIcon(cv: Canvas, icon: ImageVector, r: RectF, color: Int) {
        val p = paint(color)
        cv.save()
        cv.translate(r.left, r.top)
        cv.scale(r.width() / icon.viewportWidth, r.height() / icon.viewportHeight)
        fun walk(g: VectorGroup) {
            for (n in g) when (n) {
                is VectorPath -> {
                    val path = PathParser().addPathNodes(n.pathData).toPath().asAndroidPath()
                    path.fillType = if (n.pathFillType == androidx.compose.ui.graphics.PathFillType.EvenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
                    cv.drawPath(path, p)
                }
                is VectorGroup -> walk(n)
            }
        }
        walk(icon.root)
        cv.restore()
    }

    fun register(style: Style, dark: Boolean) {
        registerImages(dark) { id, bitmap -> style.addImage(id, bitmap) }
        // Liberty supplies only light road-number plates. Keep their viewport orientation and spacing.
        for (digits in 1..6) {
            val width = 9f + digits * 6.8f
            style.addImage("kite-road-night-$digits", image(width, 16f) { canvas ->
                val bounds = RectF(0.5f, 0.5f, width - 0.5f, 15.5f)
                canvas.drawRoundRect(bounds, 3f, 3f, paint(0xFF202C3A.toInt()))
                canvas.drawRoundRect(bounds, 3f, 3f, paint(0xFF73879D.toInt(), Paint.Style.STROKE, 1f))
            })
        }
    }

    fun transitGlyph(vehicle: Vehicle): ImageVector = when (vehicle) {
        Vehicle.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
        Vehicle.BUS -> Icons.Filled.DirectionsBus
        Vehicle.TROLLEYBUS -> Icons.Filled.DirectionsBus
        Vehicle.METRO -> Icons.Filled.Subway
        Vehicle.TRAM -> Icons.Filled.Tram
        Vehicle.TRAIN -> Icons.Filled.Train
        Vehicle.FERRY -> Icons.Filled.DirectionsBoat
        Vehicle.OTHER -> Icons.Filled.DirectionsTransit
    }

    private val transitModeKeys = listOf("TRAIN", "METRO", "TRAM", "BUS", "TROLLEYBUS", "FERRY", "CABLE", "OTHER", "WALK")

    private fun vehicleForModeKey(key: String): Vehicle = when (key) {
        "TRAIN" -> Vehicle.TRAIN
        "METRO" -> Vehicle.METRO
        "TRAM" -> Vehicle.TRAM
        "BUS" -> Vehicle.BUS
        "TROLLEYBUS" -> Vehicle.TROLLEYBUS
        "FERRY" -> Vehicle.FERRY
        "CABLE" -> Vehicle.TRAM
        "WALK" -> Vehicle.WALK
        else -> Vehicle.OTHER
    }

    private fun glyphInkForFill(fillColor: Int): Int {
        val r = Color.red(fillColor) / 255.0
        val g = Color.green(fillColor) / 255.0
        val b = Color.blue(fillColor) / 255.0
        val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return if (lum > 0.62) 0xFF0F172A.toInt() else Color.WHITE
    }

    /** Draws a distinct pictogram for each of the 7 transit modes (including cable car & trolleybus poles). */
    private fun drawTransitModeGlyph(cv: Canvas, key: String, bounds: RectF, ink: Int) {
        when (key) {
            "CABLE" -> {
                val cx = bounds.centerX()
                val w = bounds.width()
                val h = bounds.height()
                val stroke = paint(ink, Paint.Style.STROKE, (w * 0.10f).coerceAtLeast(1.1f))
                // Slanted overhead cable
                cv.drawLine(bounds.left + w * 0.06f, bounds.top + h * 0.22f, bounds.right - w * 0.06f, bounds.top + h * 0.08f, stroke)
                // Hanger arm
                cv.drawLine(cx, bounds.top + h * 0.15f, cx, bounds.top + h * 0.40f, stroke)
                // Cabin body
                val cabin = RectF(bounds.left + w * 0.16f, bounds.top + h * 0.40f, bounds.right - w * 0.16f, bounds.bottom - h * 0.08f)
                cv.drawRoundRect(cabin, w * 0.14f, w * 0.14f, paint(ink))
                // Two little windows carved in translucent dark/contrast
                val winColor = if (ink == Color.WHITE) 0x660F172A else 0x55FFFFFF
                val winTop = cabin.top + cabin.height() * 0.18f
                val winBot = cabin.top + cabin.height() * 0.56f
                val gap = cabin.width() * 0.09f
                cv.drawRoundRect(RectF(cabin.left + gap, winTop, cx - gap * 0.5f, winBot), 1f, 1f, paint(winColor))
                cv.drawRoundRect(RectF(cx + gap * 0.5f, winTop, cabin.right - gap, winBot), 1f, 1f, paint(winColor))
            }
            "TROLLEYBUS" -> {
                val w = bounds.width()
                val h = bounds.height()
                val pole = paint(ink, Paint.Style.STROKE, (w * 0.085f).coerceAtLeast(1.0f))
                // Twin overhead trolley poles rising above the bus roof
                cv.drawLine(bounds.left + w * 0.34f, bounds.top + h * 0.28f, bounds.left + w * 0.18f, bounds.top + h * 0.04f, pole)
                cv.drawLine(bounds.right - w * 0.34f, bounds.top + h * 0.28f, bounds.right - w * 0.18f, bounds.top + h * 0.04f, pole)
                val body = RectF(bounds.left + w * 0.04f, bounds.top + h * 0.18f, bounds.right - w * 0.04f, bounds.bottom)
                drawIcon(cv, Icons.Filled.DirectionsBus, body, ink)
            }
            else -> drawIcon(cv, transitGlyph(vehicleForModeKey(key)), bounds, ink)
        }
    }

    private fun drawModeBadgeShape(cv: Canvas, key: String, cx: Float, cy: Float, radius: Float, paint: Paint) {
        when (key) {
            "TRAIN", "CABLE" -> {
                val r = radius * 0.96f
                val corner = radius * 0.42f
                cv.drawRoundRect(RectF(cx - r, cy - r, cx + r, cy + r), corner, corner, paint)
            }
            "METRO" -> {
                // Crisp octagon-like rounded diamond/shield for Metro distinction
                val r = radius * 0.98f
                val corner = radius * 0.62f
                cv.drawRoundRect(RectF(cx - r, cy - r, cx + r, cy + r), corner, corner, paint)
            }
            else -> cv.drawCircle(cx, cy, radius, paint)
        }
    }

    private var atlasTheme: MarkerTheme? = null
    private var atlasDark: Boolean? = null
    private var atlas: Map<String, Bitmap> = emptyMap()
    private fun overlayImages(dark: Boolean): Map<String, Bitmap> {
        val theme = AppSettings.markerTheme
        if (theme == atlasTheme && dark == atlasDark) return atlas
        val rimColor = if (dark) 0xFF0F172A.toInt() else Color.WHITE
        val outerDarkHalo = 0x55FFFFFF
        val images = buildMap {
            fun add(id: String, bitmap: Bitmap) { put(id, bitmap) }
            // Compact directional pointer hugging the 26x26 vehicle circle edge (zero floating gap).
            add("live-transit-direction", imageHiRes(36f, 36f) { cv ->
                val pointer = android.graphics.Path().apply {
                    moveTo(18f, 1.4f)
                    lineTo(13.8f, 8.2f)
                    lineTo(18f, 6.7f)
                    lineTo(22.2f, 8.2f)
                    close()
                }
                cv.drawPath(pointer, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (dark) 0xEE0F172A.toInt() else 0xCC0F172A.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 2.0f
                    strokeJoin = Paint.Join.ROUND
                })
                cv.drawPath(pointer, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (dark) 0xFFF8FAFC.toInt() else Color.WHITE
                    style = Paint.Style.FILL
                })
            })
            for (key in transitModeKeys) {
                val vehicle = vehicleForModeKey(key)
                val modeColor = TransitColors.symbolColorInt(key, vehicle, dark)
                val ink = glyphInkForFill(modeColor)
                // Transit stop icon (distinct color & shape per mode, WCAG-lifted in dark mode).
                add("transit-stop-$key", imageHiRes(26f, 26f) { cv ->
                    drawModeBadgeShape(cv, key, 13f, 13.7f, 10.6f, paint(if (dark) 0x55000000 else 0x360A131C))
                    if (dark) {
                        drawModeBadgeShape(cv, key, 13f, 13f, 11.2f, paint(outerDarkHalo, Paint.Style.STROKE, 0.9f))
                    }
                    drawModeBadgeShape(cv, key, 13f, 13f, 10.4f, paint(modeColor))
                    drawModeBadgeShape(cv, key, 13f, 13f, 10.4f, paint(rimColor, Paint.Style.STROKE, 1.8f))
                    drawTransitModeGlyph(cv, key, RectF(6.8f, 6.8f, 19.2f, 19.2f), ink)
                })
                // Vela-style centered selected stop highlight (drawn ABOVE TRANSIT_STOPS).
                add("transit-stop-selected-$key", imageHiRes(44f, 44f) { cv ->
                    val haloColor = (modeColor and 0x00FFFFFF) or (if (dark) 0x52000000 else 0x38000000)
                    drawModeBadgeShape(cv, key, 22f, 22f, 19.8f, paint(haloColor))
                    drawModeBadgeShape(cv, key, 22f, 23.2f, 15.8f, paint(if (dark) 0x66000000 else 0x3E0A131C))
                    // Contrasting outer ring
                    drawModeBadgeShape(cv, key, 22f, 22f, 15.8f, paint(if (dark) 0xFFF1F5F9.toInt() else Color.WHITE))
                    if (dark) {
                        drawModeBadgeShape(cv, key, 22f, 22f, 14.3f, paint(0xFF0F172A.toInt()))
                    }
                    drawModeBadgeShape(cv, key, 22f, 22f, if (dark) 13.1f else 13.4f, paint(modeColor))
                    drawTransitModeGlyph(cv, key, RectF(14.0f, 14.0f, 30.0f, 30.0f), ink)
                })
                // Classic live vehicle badge (mode pictogram inside crisp colored badge).
                add("live-vehicle-badge-$key", imageHiRes(26f, 26f) { cv ->
                    cv.drawCircle(13f, 13.8f, 10.6f, paint(if (dark) 0x58000000 else 0x3A0A131C))
                    cv.drawCircle(13f, 13f, 10.4f, paint(modeColor))
                    if (dark) {
                        cv.drawCircle(13f, 13f, 10.8f, paint(0xE6F8FAFC.toInt(), Paint.Style.STROKE, 1.5f))
                        cv.drawCircle(13f, 13f, 9.5f, paint(0xFF0F172A.toInt(), Paint.Style.STROKE, 0.9f))
                    } else {
                        cv.drawCircle(13f, 13f, 10.4f, paint(Color.WHITE, Paint.Style.STROKE, 1.9f))
                    }
                    drawTransitModeGlyph(cv, key, RectF(6.8f, 6.8f, 19.2f, 19.2f), ink)
                })
                add("transit-vehicle-$key", image(19f, 19f) { cv ->
                    drawTransitModeGlyph(cv, key, RectF(0f, 0f, 19f, 19f), Color.WHITE)
                })
            }
            for (k in kinds) {
                add(k.name, dot(k.icon, k.color))
                add("search-${k.name}", placeBadge(k.icon, k.color, search = true))
            }
            add("search-cat-default", placeBadge(Icons.Filled.Place, c(0x2679D8), search = true))
            for ((key, glyph) in osmIcons) {
                val (icon, tint) = glyph
                add("open-$key", placeBadge(icon, c(tint.toLong()), search = false))
                add("search-open-$key", placeBadge(icon, c(tint.toLong()), search = true))
            }
            add("cat-default", dot(Icons.Filled.FiberManualRecord, c(0x5F6F82)))
            add("pin-selected", selectedPin())
            add("pin-origin", originDot())
            add("road-pill", bubble(c(0x2DD4BF), c(0x0F766E)))
            add("cam-speed", speedCamera())
            add("cam-plate", plateCamera())
            add("cam-surveillance", badge(c(0x22863A)) { cv, _ -> drawIcon(cv, Icons.Filled.Videocam, RectF(12f, 12f, 34f, 34f), Color.WHITE) })
            add("traffic-light", trafficLight())
            add("road-stop", stopSign())
            add("road-give-way", giveWaySign())
            app.kite.core.Overpass.ControlKind.entries.filter { it.warning }.forEach { kind ->
                add("warning-sign-${kind.name}", dot(app.kite.ui.warningSignIcon(kind), c(0xAB5917)))
            }
            add("road-crossing", dot(Icons.Filled.Train, c(0x91602C)))
            add("pedestrian-crossing", dot(Icons.AutoMirrored.Filled.DirectionsWalk, c(0x126782)))
            add("osm-drinking_water", dot(Icons.Filled.WaterDrop, c(0x227FA8)))
            add("osm-toilets", dot(Icons.Filled.Wc, c(0x546294)))
            add("indoor-elevator", dot(Icons.Filled.Elevator, c(0x256E73)))
            add("indoor-stairs", dot(Icons.Filled.Stairs, c(0x256E73)))
            add("osm-transit", dot(Icons.Filled.Tram, c(0x4D66BB)))
            add("osm-bicycle_parking", dot(Icons.Filled.PedalBike, c(0x227D6B)))
            // Live camera photos: sky blue for road cameras, violet for Windy's scenic webcams.
            add("livecam-road", dot(Icons.Filled.Videocam, c(0x0284C7)))
            add("livecam-web", dot(Icons.Filled.Landscape, c(0x7C3AED)))
            for (k in WazeAlert.Kind.entries) add("waze-${k.key}", waze(k))
            for (style in RouteArrowStyle.entries) add(style.sprite, turnHead(style))
            add("route-chevron", routeChevron())
            add("pin-stop", dot(Icons.Filled.RadioButtonChecked, c(0x5F6368)))
            add("mine-home", dot(Icons.Filled.Home, c(0x1A73E8)))
            add("mine-work", dot(Icons.Filled.Work, c(0x8D6E63)))
            add("mine-parking", dot(Icons.Filled.LocalParking, c(0x1967D2)))
            add("mine-saved", dot(Icons.Filled.Bookmark, c(0x0F9D58)))
            for (hex in PlaceFolder.palette) {
                add(folderSprite(hex), dot(Icons.Filled.Bookmark, android.graphics.Color.parseColor(hex)))
            }
        }
        atlasTheme = theme
        atlasDark = dark
        atlas = images
        return images
    }

    internal fun savedGlyph(glyph: SavedGlyph, colorHex: String): Bitmap {
        val color = android.graphics.Color.parseColor(colorHex)
        glyph.vector?.let { return dot(it, color) }
        val symbol = glyph.symbol ?: return dot(Icons.Filled.Bookmark, color)
        return image(28f, 28f) { canvas ->
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            canvas.drawCircle(14f, 14f, 12.5f, fill)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = Color.WHITE
                typeface = SavedGlyph.typeface
                textSize = 17f
                textAlign = Paint.Align.CENTER
            }
            val bounds = Rect()
            ink.getTextBounds(symbol, 0, symbol.length, bounds)
            canvas.drawText(symbol, 14f, 14f - bounds.exactCenterY(), ink)
        }
    }

    fun folderSprite(colorHex: String): String = PlaceFolder.spriteId(colorHex)

    fun registerImages(dark: Boolean, accentArgb: Int? = null, add: (String, Bitmap) -> Unit) {
        overlayImages(dark).forEach { (id, asset) -> add(id, asset) }
        add("station-access", badge(c(0x00796B)) { cv, _ ->
            drawIcon(cv, Icons.Filled.MeetingRoom, RectF(10f, 10f, 36f, 36f), Color.WHITE)
        })
        for (marker in DriveMarker.entries) {
            val bitmap = drivePuck(marker, dark, accentArgb = accentArgb)
            add(marker.sprite, bitmap)
            add(marker.mapSprite, scaledMapPuck(bitmap))
        }
        add("heading-cone", image(68f, 68f) { canvas ->
            val center = 34f
            val cone = Path().apply {
                moveTo(center, center)
                arcTo(RectF(4f, 4f, 64f, 64f), -118f, 56f, false)
                close()
            }
            val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    center, center, 30f,
                    intArrayOf(c(0x22B8EC, 0.56f), c(0x16A8DE, 0.28f), c(0x16A8DE, 0.0f)),
                    floatArrayOf(0.0f, 0.52f, 1.0f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawPath(cone, beamPaint)
        })
    }

    /** Crisp Material 3 Expressive floating road-name pill for upcoming navigation turns (2x supersampled). */
    fun nextRoadCallout(label: String, dark: Boolean, accentArgb: Int): Bitmap {
        val scale = 2f * density
        val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.WHITE else 0xFF0F172A.toInt()
            textSize = 13.5f * scale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val text = android.text.TextUtils.ellipsize(label.trim(), textPaint, 146f * scale,
            android.text.TextUtils.TruncateAt.END).toString()
        val textW = textPaint.measureText(text)
        val padH = 14f * scale
        val w = (textW + padH * 2f).coerceIn(58f * scale, 220f * scale)
        val h = 30f * scale
        val shadowPad = 5f * scale
        val bw = (174f * scale + shadowPad * 2f).toInt().coerceAtLeast(1)
        val bh = (h + shadowPad * 2f).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        bmp.density = KiteApp.app.resources.displayMetrics.densityDpi
        val cv = Canvas(bmp)
        val rect = RectF((bw - w) / 2f, shadowPad, (bw + w) / 2f, shadowPad + h)
        val radius = h / 2f

        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(if (dark) 120 else 64, 0, 0, 0)
            maskFilter = android.graphics.BlurMaskFilter(3.5f * scale, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        cv.drawRoundRect(RectF(rect.left, rect.top + 1.5f * scale, rect.right, rect.bottom + 1.5f * scale), radius, radius, shadow)

        val fillColor = if (dark) {
            androidx.core.graphics.ColorUtils.blendARGB(0xFF1A1E26.toInt(), accentArgb, 0.24f)
        } else {
            androidx.core.graphics.ColorUtils.blendARGB(0xFFFFFFFF.toInt(), accentArgb, 0.10f)
        }
        cv.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor })

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * scale
            color = accentArgb
        }
        cv.drawRoundRect(rect, radius, radius, rimPaint)

        val fm = textPaint.fontMetrics
        val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f
        cv.drawText(text, rect.centerX(), baseline, textPaint)
        return bmp
    }

    /** The head of the turn arrow drawn on the road in 6 sleek styles, pointing up. */
    fun turnHead(style: RouteArrowStyle = RouteArrowStyle.OUTLINED, accentHex: String? = null) = image(64f, 60f) { cv ->
        val edgeColor = Color.parseColor(style.resolvedEdge(accentHex))
        val fillColor = Color.parseColor(style.resolvedFill(accentHex))
        val coreColor = Color.parseColor(style.resolvedCore(accentHex))
        when (style) {
            RouteArrowStyle.OUTLINED -> {
                val p = Path().apply { moveTo(32f, 8f); lineTo(55f, 45f); lineTo(9f, 45f); close() }
                cv.drawPath(p, paint(edgeColor, Paint.Style.STROKE, 8f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
                cv.drawPath(p, paint(fillColor))
            }
            RouteArrowStyle.SOLID -> {
                val p = Path().apply { moveTo(32f, 6f); lineTo(55f, 48f); lineTo(32f, 36f); lineTo(9f, 48f); close() }
                cv.drawPath(p, paint(edgeColor, Paint.Style.STROKE, 7.5f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
                cv.drawPath(p, paint(fillColor))
            }
            RouteArrowStyle.OPEN -> {
                // Sleek twin nested chevrons — sharp, readable, and modern.
                val top = Path().apply { moveTo(14f, 31f); lineTo(32f, 11f); lineTo(50f, 31f) }
                val bot = Path().apply { moveTo(18f, 46f); lineTo(32f, 30f); lineTo(46f, 46f) }
                val outer = paint(edgeColor, Paint.Style.STROKE, 11f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
                val inner = paint(fillColor, Paint.Style.STROKE, 5.8f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
                cv.drawPath(top, outer); cv.drawPath(bot, outer)
                cv.drawPath(top, inner); cv.drawPath(bot, inner)
            }
            RouteArrowStyle.NEON -> {
                val p = Path().apply { moveTo(32f, 6f); lineTo(56f, 46f); lineTo(32f, 38f); lineTo(8f, 46f); close() }
                cv.drawPath(p, paint(edgeColor, Paint.Style.STROKE, 11f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
                cv.drawPath(p, paint(fillColor))
                val core = Path().apply { moveTo(32f, 15f); lineTo(44f, 37f); lineTo(32f, 33f); lineTo(20f, 37f); close() }
                cv.drawPath(core, paint(Color.WHITE))
            }
            RouteArrowStyle.MINIMAL -> {
                val p = Path().apply {
                    moveTo(32f, 9f)
                    quadTo(34.5f, 9f, 52f, 40f)
                    quadTo(53.5f, 43.5f, 49f, 44.5f)
                    quadTo(32f, 40.5f, 15f, 44.5f)
                    quadTo(10.5f, 43.5f, 12f, 40f)
                    quadTo(29.5f, 9f, 32f, 9f)
                    close()
                }
                cv.drawPath(p, paint(edgeColor, Paint.Style.STROKE, 7.5f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
                cv.drawPath(p, paint(fillColor))
            }
            RouteArrowStyle.MATERIAL3 -> {
                // Material 3 Expressive: soft pill-rounded arrowhead inside a tonal circular container feel
                val outer = Path().apply {
                    moveTo(32f, 7f)
                    cubicTo(36f, 7f, 49f, 27f, 54f, 39f)
                    cubicTo(56.5f, 45f, 52f, 49.5f, 46f, 47.5f)
                    quadTo(32f, 42.5f, 18f, 47.5f)
                    cubicTo(12f, 49.5f, 7.5f, 45f, 10f, 39f)
                    cubicTo(15f, 27f, 28f, 7f, 32f, 7f)
                    close()
                }
                cv.drawPath(outer, paint(edgeColor, Paint.Style.STROKE, 9f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
                cv.drawPath(outer, paint(fillColor))
                val core = Path().apply {
                    moveTo(32f, 16f)
                    quadTo(40f, 29f, 44f, 39f)
                    quadTo(32f, 35f, 20f, 39f)
                    quadTo(24f, 29f, 32f, 16f)
                    close()
                }
                cv.drawPath(core, paint(coreColor))
            }
        }
    }

    fun speedCamera() = badge(c(0xEF6C00)) { cv, amber ->
        cv.drawRoundRect(RectF(15f, 12f, 31f, 32f), 3f, 3f, paint(Color.WHITE))
        cv.drawCircle(23f, 20f, 4.6f, paint(amber))
        cv.drawCircle(23f, 20f, 2f, paint(Color.WHITE))
        cv.drawRect(RectF(18f, 26.5f, 28f, 29.5f), paint(amber))
    }

    fun trafficLight() = image(14f, 30f) { cv ->
        cv.drawRoundRect(RectF(0f, 0f, 14f, 30f), 5f, 5f, paint(Color.WHITE))
        cv.drawRoundRect(RectF(1.5f, 1.5f, 12.5f, 28.5f), 4f, 4f, paint(c(0x263238)))
        listOf(0xFF3B30L, 0xFFB300L, 0x34C759L).forEachIndexed { i, col -> cv.drawOval(RectF(3.5f, 3.5f + i * 8, 10.5f, 10.5f + i * 8), paint(c(col))) }
    }

    fun plateCamera() = badge(c(0x7B1FA2)) { cv, purple ->
        val w = paint(Color.WHITE)
        cv.drawRoundRect(RectF(12f, 18f, 30f, 27f), 2f, 2f, w)
        cv.drawCircle(31f, 22.5f, 4.2f, w)
        cv.drawCircle(31f, 22.5f, 2f, paint(purple))
        val arm = paint(Color.WHITE, Paint.Style.STROKE, 2.4f).apply { strokeCap = Paint.Cap.BUTT }
        cv.drawLine(17f, 18f, 17f, 12f, arm)
        cv.drawLine(12f, 12f, 24f, 12f, arm)
    }

    fun wazeIcon(k: WazeAlert.Kind): ImageVector = when (k) {
        WazeAlert.Kind.POLICE -> Icons.Filled.Shield
        WazeAlert.Kind.ACCIDENT -> Icons.Filled.CarCrash
        WazeAlert.Kind.HAZARD -> Icons.Filled.Warning
        WazeAlert.Kind.WEATHER -> Icons.Filled.Cloud
        WazeAlert.Kind.ROADWORKS -> Icons.Filled.Construction
        WazeAlert.Kind.CLOSURE -> Icons.Filled.Block
        WazeAlert.Kind.JAM -> Icons.Filled.Traffic
    }

    fun wazeColor(k: WazeAlert.Kind): Long = when (k) {
        WazeAlert.Kind.POLICE -> 0x1E88E5
        WazeAlert.Kind.ACCIDENT, WazeAlert.Kind.JAM -> 0xD93025
        WazeAlert.Kind.HAZARD -> 0xF29900
        WazeAlert.Kind.WEATHER -> 0x00897B
        WazeAlert.Kind.ROADWORKS -> 0xE8710A
        WazeAlert.Kind.CLOSURE -> 0xB71C1C
    }

    fun waze(k: WazeAlert.Kind) = if (AppSettings.markerTheme.let { it == MarkerTheme.CLASSIC || it == MarkerTheme.VELA })
        badge(c(wazeColor(k))) { cv, _ -> drawIcon(cv, wazeIcon(k), RectF(12f, 12f, 34f, 34f), Color.WHITE) }
        else image(34.5f, 34.5f) { drawThemePlate(it, wazeIcon(k), c(wazeColor(k)), 34.5f, emphasized = true) }

    /** A 46-unit badge drawn at 34.5 dp: white rim, colored field, then the glyph. */
    private fun badge(color: Int, glyph: (Canvas, Int) -> Unit) = image(34.5f, 34.5f) { cv ->
        cv.scale(0.75f, 0.75f)
        cv.drawRoundRect(RectF(2f, 2f, 44f, 44f), 11f, 11f, paint(Color.WHITE))
        cv.drawRoundRect(RectF(4.5f, 4.5f, 41.5f, 41.5f), 9f, 9f, paint(color))
        glyph(cv, color)
    }

    private fun dot(icon: ImageVector, color: Int) = image(28f, 28f) { cv ->
        if (drawThemePlate(cv, icon, color, 28f)) return@image
        val r = RectF(1.5f, 1.5f, 26.5f, 26.5f)
        cv.drawOval(r, paint(color))
        cv.drawOval(r, paint(Color.WHITE, Paint.Style.STROKE, 2f))
        val g = if (icon == Icons.Filled.FiberManualRecord) 3.6f else 6.5f
        drawIcon(cv, icon, RectF(14f - g, 14f - g, 14f + g, 14f + g), Color.WHITE)
    }

    /** Vela-style ambient POI pins, centered at the place so the tail doesn't shift the marker. */
    fun registerMapPlaces(style: Style, satellite: Boolean, theme: MarkerTheme) =
        registerMapPlaces(satellite, theme) { id, bitmap -> style.addImage(id, bitmap) }

    private var placeAtlasKey: Pair<MarkerTheme, Boolean>? = null
    private var placeAtlas = emptyMap<String, Bitmap>()

    fun registerMapPlaces(satellite: Boolean, theme: MarkerTheme, register: (String, Bitmap) -> Unit) {
        val key = theme to satellite
        if (placeAtlasKey != key) {
            placeAtlas = buildMap {
                for (kind in kinds) {
                    val category = kind.name.removePrefix("cat-")
                    put("poi-$category", ambientBadge(kind.icon, kind.color, satellite, theme))
                }
                put("poi-default", ambientBadge(Icons.Filled.FiberManualRecord, c(0x5F6F82), satellite, theme))
            }
            placeAtlasKey = key
        }
        placeAtlas.forEach { (id, asset) -> register(id, asset) }
    }

    /** Marker silhouette and proportions adapted from Vela's PoiIcons (GPL-3.0). */
    private fun ambientBadge(icon: ImageVector, categoryColor: Int, satellite: Boolean = false, theme: MarkerTheme = AppSettings.markerTheme): Bitmap {
        if (theme == MarkerTheme.VELA) return velaPlace(icon, categoryColor, 43f, search = false, satellite = satellite)
        return image(29f, 29f) { cv ->
            if (drawThemePlate(cv, icon, categoryColor, 29f, theme = theme)) return@image
            val center = 14.5f
            val tip = 27.5f
            val rim = 9.7f
            val ratio = rim / (tip - center)
            val tangent = rim * kotlin.math.sqrt(1 - ratio * ratio)
            val pin = Path().apply {
                addCircle(center, center, rim, Path.Direction.CW)
                op(Path().apply {
                    moveTo(center - tangent, center + rim * ratio)
                    lineTo(center, tip)
                    lineTo(center + tangent, center + rim * ratio)
                    close()
                }, Path.Op.UNION)
            }
            cv.save()
            cv.translate(0f, 0.9f)
            cv.drawPath(pin, paint(0x500E1A28).apply {
                maskFilter = android.graphics.BlurMaskFilter(1.05f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            })
            cv.restore()
            val topColor = mixColor(categoryColor, Color.WHITE, 0.14f)
            val bottomColor = shadeColor(categoryColor, 0.80f)
            cv.drawPath(pin, paint(if (satellite) Color.WHITE else Color.WHITE))
            val innerPaint = paint(categoryColor).apply {
                shader = LinearGradient(0f, 5f, 0f, 24f, intArrayOf(topColor, categoryColor, bottomColor), null, Shader.TileMode.CLAMP)
            }
            cv.drawCircle(center, center, 8.2f, innerPaint)
            val g = if (icon == Icons.Filled.FiberManualRecord) 3.1f else 5.4f
            drawIcon(cv, icon, RectF(center - g, center - g, center + g, center + g), Color.WHITE)
        }
    }

    enum class Sample { GOOGLE, OSM, SEARCH, WAZE }

    fun sample(type: Sample): Bitmap = when (type) {
        Sample.GOOGLE -> ambientBadge(Icons.Filled.LocalCafe, c(0xE8710A))
        Sample.OSM -> placeBadge(Icons.Filled.WaterDrop, c(0x227FA8), search = false)
        Sample.SEARCH -> placeBadge(Icons.Filled.LocalGasStation, c(0x2679D8), search = true)
        Sample.WAZE -> waze(WazeAlert.Kind.POLICE)
    }

    private val stripBadgeCache = HashMap<String, Bitmap>()

    fun stripBadge(icon: ImageVector, tint: Int): Bitmap {
        val key = "${AppSettings.markerTheme.name}|${icon.name}|$tint"
        return stripBadgeCache.getOrPut(key) {
            image(32f, 32f) {
                if (!drawThemePlate(it, icon, tint, 32f)) drawIcon(it, icon, RectF(0f, 0f, 32f, 32f), tint)
            }
        }
    }

    private fun selectedPin() = image(34f, 46f) { cv ->
        val p = Path().apply {
            moveTo(17f, 44f)
            cubicTo(13f, 37f, 6f, 29f, 3.5f, 23f)
            arcTo(RectF(2f, 2f, 32f, 32f), 154.8f, 230.4f, false)
            cubicTo(28f, 29f, 21f, 37f, 17f, 44f)
            close()
        }
        cv.drawPath(p, paint(c(0xEA4335)))
        cv.drawPath(p, paint(c(0xA50E0E), Paint.Style.STROKE, 1.5f))
        cv.drawOval(RectF(12f, 12f, 22f, 22f), paint(c(0x7A0B0B)))
    }

    private fun originDot() = image(22f, 22f) { cv ->
        cv.drawOval(RectF(1f, 1f, 21f, 21f), paint(Color.WHITE))
        cv.drawOval(RectF(4f, 4f, 18f, 18f), paint(c(0x14B8A6), Paint.Style.STROKE, 4f))
    }

    private val vehicleArt = mutableMapOf<Int, Bitmap>()

    fun scaledMapPuck(bitmap: Bitmap): Bitmap = image(72f, 72f) { canvas ->
        canvas.drawBitmap(bitmap, null, RectF(0f, 0f, 72f, 72f), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    /** Crisp red octagon STOP traffic sign with white rim and bold white STOP lettering. */
    private fun stopSign(): Bitmap = image(44f, 44f) { cv ->
        val p = 4.5f
        val s = 44f - 2f * p
        val cCut = s * 0.2929f
        fun octagonPath(inset: Float): Path {
            val l = p + inset
            val r = 44f - p - inset
            val cut = (r - l) * 0.2929f
            return Path().apply {
                moveTo(l + cut, l)
                lineTo(r - cut, l)
                lineTo(r, l + cut)
                lineTo(r, r - cut)
                lineTo(r - cut, r)
                lineTo(l + cut, r)
                lineTo(l, r - cut)
                lineTo(l, l + cut)
                close()
            }
        }
        // Subtle drop shadow
        cv.save(); cv.translate(0f, 1.8f)
        cv.drawPath(octagonPath(-0.8f), paint(c(0x000000, 0.30f)).apply {
            maskFilter = BlurMaskFilter(2.5f, BlurMaskFilter.Blur.NORMAL)
        })
        cv.restore()
        // Outer white plate + red octagon fill + crisp inner white trim
        cv.drawPath(octagonPath(-1.2f), paint(Color.WHITE))
        cv.drawPath(octagonPath(0.6f), paint(c(0xD91E2A)))
        cv.drawPath(octagonPath(2.4f), paint(Color.WHITE, Paint.Style.STROKE, 1.3f))
        // Bold centered STOP text
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 10.6f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.04f
        }
        val fm = textPaint.fontMetrics
        val baseline = 22f - (fm.ascent + fm.descent) / 2f
        cv.drawText("STOP", 22f, baseline, textPaint)
    }

    /** Crisp European Give Way (Dej přednost v jízdě) inverted red-bordered white triangle. */
    private fun giveWaySign(): Bitmap = image(44f, 44f) { cv ->
        fun triPath(inset: Float): Path {
            val top = 5.5f + inset * 0.85f
            val bottom = 39.5f - inset * 1.35f
            val left = 4.2f + inset * 1.15f
            val right = 39.8f - inset * 1.15f
            return Path().apply {
                moveTo(left, top)
                lineTo(right, top)
                lineTo(22f, bottom)
                close()
            }
        }
        val roundJoin = CornerPathEffect(3.2f)
        // Subtle drop shadow
        cv.save(); cv.translate(0f, 1.8f)
        cv.drawPath(triPath(-0.8f), paint(c(0x000000, 0.28f)).apply {
            pathEffect = roundJoin
            maskFilter = BlurMaskFilter(2.4f, BlurMaskFilter.Blur.NORMAL)
        })
        cv.restore()
        // Thin white halo, vivid red outer triangle, crisp white inner triangle
        cv.drawPath(triPath(-1.0f), paint(Color.WHITE).apply { pathEffect = roundJoin })
        cv.drawPath(triPath(0.5f), paint(c(0xD91E2A)).apply { pathEffect = roundJoin })
        cv.drawPath(triPath(4.8f), paint(Color.WHITE).apply { pathEffect = CornerPathEffect(1.6f) })
    }

    fun drivePuck(marker: DriveMarker, dark: Boolean, tilted: Boolean = false, accentArgb: Int? = null): Bitmap = when (marker) {
        DriveMarker.ARROW -> puck(dark)
        DriveMarker.MATERIAL3 -> material3Puck(dark, accentArgb)
        DriveMarker.SPORT_GT -> sportGtPuck(tilted)
        DriveMarker.SUV_EV -> suvEvPuck(tilted)
        DriveMarker.VAN -> {
            val artwork = marker.top ?: return puck(dark)
            vehicleArt.getOrPut(artwork) {
                val sprite = BitmapFactory.decodeResource(KiteApp.app.resources, artwork)
                image(76f, 76f) { canvas ->
                    canvas.drawBitmap(sprite, null, RectF(3f, 3f, 73f, 73f), Paint(Paint.FILTER_BITMAP_FLAG))
                }.also { sprite.recycle() }
            }
        }
    }

    /** Expressive Material 3 navigation puck: tonal halo + crisp circular container + accented chevron. */
    private fun material3Puck(dark: Boolean, accentArgb: Int?): Bitmap = image(76f, 76f) { cv ->
        val rawAccent = accentArgb ?: runCatching {
            AppSettings.mapUiAccent?.let(Color::parseColor)
        }.getOrNull() ?: c(if (dark) 0x64BEFF else 0x0F766E)
        val accent = (rawAccent and 0x00FFFFFF) or (0xFF shl 24)
        val halo = (rawAccent and 0x00FFFFFF) or (0x3D shl 24)
        val surface = if (dark) c(0x1E2532) else Color.WHITE
        val ring = mixColor(accent, Color.WHITE, if (dark) 0.28f else 0.15f)
        // Soft M3 outer tonal halo
        cv.drawCircle(38f, 38f, 33f, paint(halo))
        // Drop shadow under disc
        cv.save(); cv.translate(0f, 2f)
        cv.drawCircle(38f, 38f, 23.5f, paint(c(0x000000, 0.28f)).apply {
            maskFilter = BlurMaskFilter(4.5f, BlurMaskFilter.Blur.NORMAL)
        })
        cv.restore()
        // Crisp circular badge + tonal rim
        cv.drawCircle(38f, 38f, 23.5f, paint(surface))
        cv.drawCircle(38f, 38f, 23.5f, paint(ring, Paint.Style.STROKE, 3.2f))
        // Rounded M3 directional arrow inside
        val arrow = Path().apply {
            moveTo(38f, 22f)
            cubicTo(40.2f, 22f, 48.5f, 38.5f, 51.2f, 46.8f)
            cubicTo(52.2f, 49.8f, 49.6f, 51.8f, 46.8f, 50.6f)
            quadTo(38f, 46.8f, 29.2f, 50.6f)
            cubicTo(26.4f, 51.8f, 23.8f, 49.8f, 24.8f, 46.8f)
            cubicTo(27.5f, 38.5f, 35.8f, 22f, 38f, 22f)
            close()
        }
        cv.drawPath(arrow, paint(accent))
        val sheen = Path().apply {
            moveTo(38f, 24.5f)
            lineTo(48f, 47.2f)
            quadTo(38f, 44f, 38f, 44f)
            close()
        }
        cv.drawPath(sheen, paint(c(0xFFFFFF, 0.20f)))
    }

    /** Sleek metallic silver-cobalt top-down sports coupe. */
    private fun sportGtPuck(@Suppress("UNUSED_PARAMETER") tilted: Boolean): Bitmap = image(76f, 76f) { cv ->
        cv.save()
        val bodyRect = RectF(22.5f, 10f, 53.5f, 66f)
        // Soft contact shadow
        cv.save(); cv.translate(0f, 3.2f)
        cv.drawRoundRect(RectF(21.5f, 11f, 54.5f, 67f), 14f, 16f, paint(c(0x050A14, 0.36f)).apply {
            maskFilter = BlurMaskFilter(4.5f, BlurMaskFilter.Blur.NORMAL)
        })
        cv.restore()
        // Side mirrors
        cv.drawRoundRect(RectF(18.5f, 26.5f, 23.5f, 31f), 2f, 2f, paint(c(0xCBD5E1)))
        cv.drawRoundRect(RectF(52.5f, 26.5f, 57.5f, 31f), 2f, 2f, paint(c(0xCBD5E1)))
        // Metallic body shell
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(22f, 10f, 54f, 66f, intArrayOf(c(0xF1F5F9), c(0x94A3B8), c(0x64748B)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        cv.drawRoundRect(bodyRect, 13.5f, 16f, bodyPaint)
        cv.drawRoundRect(bodyRect, 13.5f, 16f, paint(c(0xFFFFFF, 0.55f), Paint.Style.STROKE, 1.2f))
        // Hood aero creases
        cv.drawLine(29.5f, 14.5f, 31.5f, 24.5f, paint(c(0xFFFFFF, 0.35f), Paint.Style.STROKE, 1.1f))
        cv.drawLine(46.5f, 14.5f, 44.5f, 24.5f, paint(c(0xFFFFFF, 0.35f), Paint.Style.STROKE, 1.1f))
        // Dark wraparound windshield + cabin + rear glass
        val windshield = Path().apply {
            moveTo(26.5f, 25f); quadTo(38f, 21.5f, 49.5f, 25f)
            lineTo(47.2f, 35.5f); quadTo(38f, 33.8f, 28.8f, 35.5f); close()
        }
        cv.drawPath(windshield, paint(c(0x162231)))
        val roof = RectF(28.5f, 35f, 47.5f, 50.5f)
        cv.drawRoundRect(roof, 5f, 5f, paint(c(0x334155)))
        val rearGlass = Path().apply {
            moveTo(29f, 50.5f); lineTo(47f, 50.5f); lineTo(49f, 58f); quadTo(38f, 60.5f, 27f, 58f); close()
        }
        cv.drawPath(rearGlass, paint(c(0x162231)))
        // Crisp LED headlights + red tailbar
        cv.drawRoundRect(RectF(25.5f, 11.2f, 31.5f, 13.8f), 1.5f, 1.5f, paint(c(0xE0F2FE)))
        cv.drawRoundRect(RectF(44.5f, 11.2f, 50.5f, 13.8f), 1.5f, 1.5f, paint(c(0xE0F2FE)))
        cv.drawRoundRect(RectF(26.5f, 62.6f, 49.5f, 64.6f), 1.2f, 1.2f, paint(c(0xEF4444)))
        cv.restore()
    }

    /** Modern pearl-white electric SUV with panoramic glass roof & LED lightbars. */
    private fun suvEvPuck(@Suppress("UNUSED_PARAMETER") tilted: Boolean): Bitmap = image(76f, 76f) { cv ->
        cv.save()
        val bodyRect = RectF(20.5f, 9.5f, 55.5f, 66.5f)
        cv.save(); cv.translate(0f, 3.2f)
        cv.drawRoundRect(RectF(19.5f, 10.5f, 56.5f, 67.5f), 11f, 12f, paint(c(0x050A14, 0.34f)).apply {
            maskFilter = BlurMaskFilter(4.5f, BlurMaskFilter.Blur.NORMAL)
        })
        cv.restore()
        // Mirrors
        cv.drawRoundRect(RectF(16.5f, 24.5f, 21.5f, 29.5f), 2f, 2f, paint(c(0xE2E8F0)))
        cv.drawRoundRect(RectF(54.5f, 24.5f, 59.5f, 29.5f), 2f, 2f, paint(c(0xE2E8F0)))
        // Pearl white body
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(20f, 10f, 56f, 66f, intArrayOf(Color.WHITE, c(0xE2E8F0), c(0xCBD5E1)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        }
        cv.drawRoundRect(bodyRect, 10.5f, 11.5f, bodyPaint)
        cv.drawRoundRect(bodyRect, 10.5f, 11.5f, paint(c(0x94A3B8, 0.65f), Paint.Style.STROKE, 1.2f))
        // Full panoramic glass roof
        val glass = RectF(25f, 23f, 51f, 58f)
        cv.drawRoundRect(glass, 6f, 6f, paint(c(0x1E293B)))
        // Subtle sky reflection on glass
        cv.drawRoundRect(RectF(27f, 25f, 36f, 40f), 3f, 3f, paint(c(0x38BDF8, 0.16f)))
        // Roof rails
        cv.drawLine(24.5f, 27f, 24.5f, 56f, paint(c(0x94A3B8), Paint.Style.STROKE, 1.5f))
        cv.drawLine(51.5f, 27f, 51.5f, 56f, paint(c(0x94A3B8), Paint.Style.STROKE, 1.5f))
        // Full-width EV front LED lightbar & rear red bar
        cv.drawRoundRect(RectF(23.5f, 11f, 52.5f, 13.2f), 1.2f, 1.2f, paint(c(0x7DD3FC)))
        cv.drawRoundRect(RectF(24f, 63f, 52f, 65f), 1.2f, 1.2f, paint(c(0xF43F5E)))
        cv.restore()
    }

    /** The car while navigating, in Kite's teal: just the arrow, with no disc or ring around it (the light look). */
    fun puck(@Suppress("UNUSED_PARAMETER") dark: Boolean) = image(76f, 76f) { cv ->
        val outline = Path().apply { moveTo(38f, 13f); lineTo(58f, 60f); lineTo(38f, 50f); lineTo(18f, 60f); close() }
        cv.save(); cv.translate(0f, 2f)
        cv.drawPath(outline, paint(c(0x000000, 0.2f), Paint.Style.STROKE, 8f))
        cv.restore()
        cv.drawPath(outline, paint(Color.WHITE, Paint.Style.STROKE, 5f))
        cv.drawPath(outline, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(38f, 13f, 52f, 60f, c(0x99F6E4), c(0x0D9488), Shader.TileMode.CLAMP)
        })
        val shade = Path().apply { moveTo(38f, 13f); lineTo(58f, 60f); lineTo(38f, 50f); close() }
        cv.drawPath(shade, paint(c(0x064E3B, 0.3f)))
    }

    /** A chevron along the route line, pointing the way you go. */
    fun routeChevron() = image(14f, 16f) { cv ->
        val p = Path().apply { moveTo(4f, 3f); lineTo(10f, 8f); lineTo(4f, 13f) }
        cv.drawPath(p, paint(c(0x0B3B36), Paint.Style.STROKE, 3f))
    }

    data class BadgeColors(val surface: Int, val text: Int, val accent: Int, val onAccent: Int) {
        companion object {
            val FALLBACK = BadgeColors(0xFFFAFCFD.toInt(), 0xFF1E2A35.toInt(), 0xFF0C646B.toInt(), Color.WHITE)
        }
    }

    private val badgeTypeface by lazy { Typeface.create("sans-serif-rounded", Typeface.BOLD) }
    private val calloutTypeface by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    fun badgeWidth(label: String): Float = badgeText(Color.WHITE, false).measureText(label) + 24f

    private fun badgeText(color: Int, numbered: Boolean) = paint(color).apply {
        typeface = badgeTypeface
        textAlign = Paint.Align.CENTER
        textSize = if (numbered) 15f else 17f
    }

    /** The label and its filled card are a single symbol, so the entire card participates in collision detection. */
    fun mapBadge(label: String, selected: Boolean, colors: BadgeColors, numbered: Boolean): Bitmap {
        val fg = if (selected) colors.onAccent else colors.text
        val bg = if (selected) colors.accent else colors.surface
        val text = badgeText(fg, numbered)
        if (numbered) return image(36f, 36f) { canvas ->
            val center = 18f
            canvas.drawCircle(center, center + 1.5f, 15f, paint(0x450D1822))
            canvas.drawCircle(center, center, 14.8f, paint(bg))
            val ring = if (selected) Color.WHITE else colors.accent
            canvas.drawCircle(center, center, 14.8f, paint(ring, Paint.Style.STROKE, 1.65f))
            canvas.drawText(label, center, center - (text.ascent() + text.descent()) / 2f, text)
        }
        val w = text.measureText(label) + 24f
        val h = 36f
        return image(w, h) { cv ->
            val rect = RectF(2f, 1.5f, w - 2f, h - 4f)
            cv.drawRoundRect(RectF(2f, 3f, w - 2f, h - 1f), 12f, 12f, paint(0x350D1822))
            cv.drawRoundRect(rect, 12f, 12f, paint(bg))
            cv.drawRoundRect(rect, 12f, 12f, paint(if (selected) colors.onAccent else colors.accent,
                Paint.Style.STROKE, if (selected) 1.2f else 1.55f))
            cv.drawText(label, w / 2f, rect.centerY() - (text.ascent() + text.descent()) / 2f, text)
        }
    }

    fun resultBadge(
        label: String, selected: Boolean, cluster: Boolean, colors: BadgeColors, icon: String, price: String? = null,
    ): Bitmap {
        val key = icon.removePrefix("search-")
        val category = if (key.startsWith("open-")) osmIcons[key.removePrefix("open-")] else null
        val kind = kindsByName[key]
        val glyph = category?.first ?: kind?.icon ?: Icons.Filled.Place
        val foreground = if (selected) colors.onAccent else colors.text
        val fill = if (selected) colors.accent else colors.surface
        val labelFill = if (selected) colors.onAccent else colors.accent
        val labelInk = if (selected) colors.accent else colors.onAccent
        val catTint = category?.second?.let { 0xFF000000.toInt() or it } ?: kind?.color ?: colors.accent
        if (price != null && !cluster) {
            // Compact crisp Vela-style price pill with integrated circular icon badge + subtle pointer
            val pricePaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (selected) colors.onAccent else colors.text
                textSize = 11.5f
                typeface = Typeface.create(calloutTypeface, Typeface.BOLD)
            }
            val priceW = pricePaint.measureText(price)
            val pillH = 25f
            val pillW = (28f + priceW + 10f).coerceIn(64f, 126f)
            val totalW = pillW + 6f
            val totalH = pillH + 10f
            return imageHiRes(totalW, totalH) { canvas ->
                val left = 3f
                val top = 1.5f
                val box = RectF(left, top, left + pillW, top + pillH)
                val midX = box.centerX()
                val pointer = Path().apply {
                    moveTo(midX - 4.5f, box.bottom - 1.5f)
                    lineTo(midX + 4.5f, box.bottom - 1.5f)
                    lineTo(midX, box.bottom + 5.5f)
                    close()
                }
                canvas.drawRoundRect(RectF(left + 0.5f, top + 2f, left + pillW + 0.5f, top + pillH + 2f), 12.5f, 12.5f, paint(0x320A131C))
                val borderPaint = paint(if (selected) colors.onAccent else colors.accent.copyAlpha(0.75f), Paint.Style.STROKE, if (selected) 1.8f else 1.3f)
                val fillPaint = paint(fill)
                canvas.drawRoundRect(box, 12.5f, 12.5f, borderPaint)
                canvas.drawPath(pointer, borderPaint)
                canvas.drawRoundRect(box, 12.5f, 12.5f, fillPaint)
                canvas.drawPath(pointer, fillPaint)
                val iconBg = if (selected) colors.onAccent.copyAlpha(0.20f) else colors.accent.copyAlpha(0.14f)
                val iconCx = left + 12.5f
                val iconCy = box.centerY()
                canvas.drawCircle(iconCx, iconCy, 8.8f, paint(iconBg))
                drawIcon(canvas, glyph, RectF(iconCx - 5.5f, iconCy - 5.5f, iconCx + 5.5f, iconCy + 5.5f), if (selected) colors.onAccent else catTint)
                val textY = box.centerY() - (pricePaint.ascent() + pricePaint.descent()) / 2f
                canvas.drawText(price, left + 25.5f, textY, pricePaint)
            }
        }
        if (cluster) {
            // Distinct Vela-style double-ring cluster disc with bold centered count
            val countPaint = badgeText(colors.onAccent, true).apply { textSize = 13.5f }
            val side = 28f
            return imageHiRes(side * 2f, side * 2f) { canvas ->
                val cx = side
                val cy = side
                canvas.drawCircle(cx, cy + 1.5f, 19.5f, paint(0x360A131C))
                canvas.drawCircle(cx, cy, 20.5f, paint(colors.accent.copyAlpha(0.24f)))
                canvas.drawCircle(cx, cy, 15.8f, paint(colors.accent))
                canvas.drawCircle(cx, cy, 15.8f, paint(colors.onAccent.copyAlpha(0.92f), Paint.Style.STROKE, 2.1f))
                val textY = cy - (countPaint.ascent() + countPaint.descent()) / 2f
                canvas.drawText(label, cx, textY, countPaint)
            }
        }
        val text = badgeText(labelInk, true).apply { textSize = 11.5f }
        val textLabel = label
        val halfWidth = maxOf(8.5f, text.measureText(textLabel) / 2 + 5.5f)
        val side = 28f
        return imageHiRes(side * 2f, 64f) { canvas ->
            canvas.translate(side - 22f, 0f)
            canvas.drawCircle(22f, 33.5f, 14.8f, paint(0x380D1822))
            canvas.drawCircle(22f, 32f, 14.4f, paint(fill))
            canvas.drawCircle(22f, 32f, 14.4f, paint(colors.accent, Paint.Style.STROKE, if (selected) 2.2f else 1.6f))
            drawIcon(canvas, glyph, RectF(13.5f, 23.5f, 30.5f, 40.5f), if (selected) foreground else catTint)
            val center = 33f
            val tag = RectF(center - halfWidth, 8f, center + halfWidth, 23f)
            canvas.drawRoundRect(tag, 8f, 8f, paint(labelFill))
            canvas.drawRoundRect(tag, 8f, 8f, paint(fill, Paint.Style.STROKE, 1.1f))
            canvas.drawText(textLabel, center, tag.centerY() - (text.ascent() + text.descent()) / 2, text)
        }
    }

    fun publitVehicleColor(mode: String?, vehicle: Vehicle, dark: Boolean = false): Int =
        TransitColors.symbolColorInt(mode, vehicle, dark)

    /** Clean colored line shield placed along transit network routes on the map (Publiť style). */
    fun routeLineShield(line: String, fillHex: String, dark: Boolean): Bitmap {
        val text = line.trim().take(7).ifEmpty { "•" }
        val fillColor = TransitColors.strokeColorInt(fillHex, dark)
        val inkColor = TransitColors.badgeTextColorInt(fillColor)
        val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = inkColor
            textSize = if (text.length <= 3) 10.5f else 9.4f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(calloutTypeface, Typeface.BOLD)
        }
        val textW = textPaint.measureText(text)
        val cardW = (textW + 10f).coerceIn(20f, 52f)
        val cardH = 16.5f
        val pad = 2.5f
        val totalW = cardW + pad * 2f
        val totalH = cardH + pad * 2f
        val rim = if (dark) 0xFF0F172A.toInt() else Color.WHITE
        return imageHiRes(totalW, totalH) { canvas ->
            val shadow = RectF(pad, pad + 0.9f, pad + cardW, pad + cardH + 0.9f)
            val box = RectF(pad, pad, pad + cardW, pad + cardH)
            canvas.drawRoundRect(shadow, 4.8f, 4.8f, paint(if (dark) 0x55000000 else 0x330A131C))
            canvas.drawRoundRect(box, 4.8f, 4.8f, paint(fillColor))
            canvas.drawRoundRect(box, 4.8f, 4.8f, paint(rim, Paint.Style.STROKE, 1.2f))
            val textY = box.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
            canvas.drawText(text, box.centerX(), textY, textPaint)
        }
    }

    /** Publiť-style live vehicle line card: crisp colored rounded rectangle with white border & bold line number. */
    fun liveVehicleCardBadge(line: String, fillColor: Int): Bitmap {
        val text = line.trim().take(7).ifEmpty { "•" }
        val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.WHITE
            textSize = if (text.length <= 3) 13.0f else 11.2f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(calloutTypeface, Typeface.BOLD)
        }
        val textW = textPaint.measureText(text)
        val cardW = (textW + 14f).coerceIn(28f, 64f)
        val cardH = 22f
        val pad = 4f
        val totalW = cardW + pad * 2f
        val totalH = cardH + pad * 2f
        return imageHiRes(totalW, totalH) { canvas ->
            val shadow = RectF(pad, pad + 1.4f, pad + cardW, pad + cardH + 1.4f)
            val box = RectF(pad, pad, pad + cardW, pad + cardH)
            canvas.drawRoundRect(shadow, 6.5f, 6.5f, paint(0x440A131C))
            canvas.drawRoundRect(box, 6.5f, 6.5f, paint(fillColor))
            canvas.drawRoundRect(box, 6.5f, 6.5f, paint(Color.WHITE, Paint.Style.STROKE, 1.7f))
            val textY = box.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
            canvas.drawText(text, box.centerX(), textY, textPaint)
        }
    }

    fun stopCalloutBadge(
        name: String,
        rating: Double?,
        price: String?,
        detourMinutes: Int?,
        selected: Boolean,
        colors: BadgeColors,
        isFuel: Boolean,
    ): Bitmap {
        val fill = if (selected) colors.accent else colors.surface
        val titleInk = if (selected) colors.onAccent else colors.text
        val subInk = if (selected) colors.onAccent.copyAlpha(0.88f) else colors.text.copyAlpha(0.68f)
        val accentInk = if (selected) colors.onAccent else colors.accent
        val titlePaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = titleInk
            textSize = 12.2f
            hinting = Paint.HINTING_ON
            typeface = Typeface.create(calloutTypeface, Typeface.BOLD)
        }
        val pricePaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = accentInk
            textSize = 10.8f
            hinting = Paint.HINTING_ON
            typeface = Typeface.create(calloutTypeface, Typeface.BOLD)
        }
        val subPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = subInk
            textSize = 10.2f
            hinting = Paint.HINTING_ON
            typeface = calloutTypeface
        }
        val detourPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = if (selected) colors.onAccent else colors.text
            textSize = 10.0f
            hinting = Paint.HINTING_ON
            typeface = Typeface.create(calloutTypeface, Typeface.BOLD)
        }
        val title = android.text.TextUtils.ellipsize(name, titlePaint, 118f, android.text.TextUtils.TruncateAt.END).toString()
        val detourLabel = detourMinutes?.let { "+${it}m" }.orEmpty()
        val ratingLabel = rating?.let { "★ ${String.format(java.util.Locale.US, "%.1f", it)}" }.orEmpty()
        val hasPrice = !price.isNullOrBlank()
        val hasDetour = detourLabel.isNotEmpty()
        val hasRating = ratingLabel.isNotEmpty()
        val hasRow2 = hasPrice || hasDetour || hasRating

        val row1W = titlePaint.measureText(title)
        val pricePillW = if (hasPrice) pricePaint.measureText(price.orEmpty()) + 11f else 0f
        val detourPillW = if (hasDetour) detourPaint.measureText(detourLabel) + 10f else 0f
        val ratingW = if (hasRating) subPaint.measureText(ratingLabel) else 0f
        val row2Parts = buildList {
            if (pricePillW > 0f) add(pricePillW)
            if (detourPillW > 0f) add(detourPillW)
            if (ratingW > 0f) add(ratingW)
        }
        val row2W = if (row2Parts.isEmpty()) 0f else row2Parts.sum() + (row2Parts.size - 1) * 4.5f

        val iconAreaW = 31f
        val contentW = maxOf(row1W, row2W)
        val cardW = (iconAreaW + contentW + 13f).coerceIn(96f, 166f)
        val cardH = if (hasRow2) 44f else 31f
        val totalW = cardW + 6f
        val totalH = cardH + 10f
        val glyph = if (isFuel) Icons.Filled.LocalGasStation else Icons.Filled.Place
        return imageHiRes(totalW, totalH) { canvas ->
            val left = 3f
            val top = 1.5f
            val box = RectF(left, top, left + cardW, top + cardH)
            val mid = box.centerX()
            val pointer = Path().apply {
                moveTo(mid - 5.5f, box.bottom - 1.5f)
                lineTo(mid + 5.5f, box.bottom - 1.5f)
                lineTo(mid, box.bottom + 6f)
                close()
            }
            canvas.drawRoundRect(RectF(left + 0.5f, top + 2f, left + cardW + 0.5f, top + cardH + 2f), 12.5f, 12.5f, paint(0x380A131C))
            val borderPaint = paint(if (selected) colors.onAccent else colors.accent.copyAlpha(0.68f), Paint.Style.STROKE, if (selected) 2.0f else 1.4f)
            val fillPaint = paint(fill)
            canvas.drawRoundRect(box, 12.5f, 12.5f, borderPaint)
            canvas.drawPath(pointer, borderPaint)
            canvas.drawRoundRect(box, 12.5f, 12.5f, fillPaint)
            canvas.drawPath(pointer, fillPaint)

            val iconCx = left + 15.5f
            val iconCy = box.centerY()
            val iconBg = if (selected) colors.onAccent.copyAlpha(0.22f) else colors.accent.copyAlpha(0.16f)
            canvas.drawCircle(iconCx, iconCy, 10.6f, paint(iconBg))
            drawIcon(canvas, glyph, RectF(iconCx - 6.6f, iconCy - 6.6f, iconCx + 6.6f, iconCy + 6.6f), accentInk)

            val tx = left + 31f
            if (!hasRow2) {
                val ty = box.centerY() - (titlePaint.ascent() + titlePaint.descent()) / 2f
                canvas.drawText(title, tx, ty, titlePaint)
            } else {
                canvas.drawText(title, tx, top + 16.5f, titlePaint)
                var cx = tx
                val pillTop = top + 22f
                val pillBottom = top + 37.5f
                if (hasPrice) {
                    val pRect = RectF(cx, pillTop, cx + pricePillW, pillBottom)
                    val pBg = if (selected) colors.onAccent.copyAlpha(0.22f) else colors.accent.copyAlpha(0.16f)
                    canvas.drawRoundRect(pRect, 7.5f, 7.5f, paint(pBg))
                    val py = pRect.centerY() - (pricePaint.ascent() + pricePaint.descent()) / 2f
                    canvas.drawText(price.orEmpty(), cx + 5.5f, py, pricePaint)
                    cx += pricePillW + 4.5f
                }
                if (hasDetour) {
                    val dRect = RectF(cx, pillTop, cx + detourPillW, pillBottom)
                    val dBg = if (selected) colors.onAccent.copyAlpha(0.18f) else colors.text.copyAlpha(0.09f)
                    canvas.drawRoundRect(dRect, 7.5f, 7.5f, paint(dBg))
                    val dy = dRect.centerY() - (detourPaint.ascent() + detourPaint.descent()) / 2f
                    canvas.drawText(detourLabel, cx + 5f, dy, detourPaint)
                    cx += detourPillW + 4.5f
                }
                if (hasRating && cx + ratingW <= box.right - 5f) {
                    val ry = (pillTop + pillBottom) / 2f - (subPaint.ascent() + subPaint.descent()) / 2f
                    canvas.drawText(ratingLabel, cx, ry, subPaint)
                }
            }
        }
    }

    private fun Int.copyAlpha(alpha: Float): Int =
        (this and 0x00FFFFFF) or (((alpha.coerceIn(0f, 1f) * 255).toInt()) shl 24)

    fun streetCallout(name: String, fill: Int, ink: Int, border: Int): Bitmap {
        val text = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 13f
            textAlign = Paint.Align.CENTER
            typeface = calloutTypeface
        }
        val label = android.text.TextUtils.ellipsize(name, text, 156f, android.text.TextUtils.TruncateAt.END).toString()
        val width = text.measureText(label) + 22f
        return image(width * 1.85f, 34f * 1.85f) { canvas ->
            canvas.scale(1.85f, 1.85f)
            val middle = width / 2
            val box = RectF(1.5f, 1f, width - 1.5f, 26f)
            val pointer = Path().apply {
                moveTo(middle - 5f, 25f)
                lineTo(middle + 5f, 25f)
                lineTo(middle, 33.2f)
                close()
            }
            val fillPaint = paint(fill)
            val borderPaint = paint(border, Paint.Style.STROKE, 1.25f)
            canvas.drawRoundRect(box, 8f, 8f, borderPaint)
            canvas.drawPath(pointer, borderPaint)
            canvas.drawRoundRect(box, 8f, 8f, fillPaint)
            canvas.drawPath(pointer, fillPaint)
            canvas.drawText(label, middle, 13.5f - (text.ascent() + text.descent()) / 2f, text)
        }
    }

    private fun bubble(fill: Int, stroke: Int) = image(30f, 26f) { cv ->
        val r = RectF(1f, 1f, 29f, 25f)
        cv.drawRoundRect(r, 12f, 12f, paint(fill))
        cv.drawRoundRect(r, 12f, 12f, paint(stroke, Paint.Style.STROKE, 1.5f))
    }

    /** Refresh all vehicle puck sprites after a light/dark or accent switch. */
    fun swapPuck(style: Style, dark: Boolean, accentArgb: Int? = null) {
        for (marker in DriveMarker.entries) {
            val bmp = drivePuck(marker, dark, accentArgb = accentArgb)
            style.addImage(marker.sprite, bmp)
            style.addImage(marker.mapSprite, scaledMapPuck(bmp))
        }
    }

    @Suppress("unused") private val keep = PropertyFactory::class
}

internal val DriveMarker.mapSprite: String get() = "$sprite-map"
