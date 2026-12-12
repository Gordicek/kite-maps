package app.kite

import app.kite.core.FuelPrices
import app.kite.core.Place

enum class OpenPlaceGroup(val label: String, val icon: String, vararg val tags: String) {
    WATER("Drinking water", "osm-drinking_water", "drinking_water", "water_point", "water_well", "water_tap"),
    PARKING("Parking", "poi-parking", "parking", "parking_entrance", "parking_space"),
    TOILETS("Toilets", "osm-toilets", "toilets", "shower"),
    BIKE("Bicycle facilities", "osm-bicycle_parking", "bicycle", "bicycle_parking", "bicycle_rental", "bicycle_repair_station"),
    OUTDOORS("Benches, shelters and viewpoints", "poi-park", "bench", "shelter", "viewpoint", "picnic_site", "picnic_table", "park", "camp_site", "playground"),
    FOOD("Food and cafés", "poi-food", "restaurant", "cafe", "ice_cream", "food_court", "fast_food", "pub", "bar"),
    SHOP("Shops", "poi-shop", "shop", "supermarket", "bakery", "convenience", "mall", "department_store", "clothes", "shoes", "hardware", "doityourself", "electronics", "furniture", "books", "stationery", "florist", "hairdresser", "chemist", "car", "car_repair", "car_wash"),
    FUEL("Fuel and charging", "poi-gas", "fuel", "charging_station", "charging-station"),
    MEDICAL("Pharmacies and health", "poi-health", "pharmacy", "hospital", "clinic", "doctors", "dentist"),
    TRANSIT("Transit stops", "osm-transit", "bus", "bus_stop", "bus_station", "tram_stop", "rail", "railway", "station", "subway", "halt"),
    MORE("Other mapped places", "poi-default"),
}

object OpenMapStyle {
    const val TILEJSON = "https://tiles.openfreemap.org/planet"
    const val POIS = "kite-osm-pois"
    const val SOURCE = "kite-osm-tiles"
    @Volatile var refreshRevision: Int = 0

    fun tileJsonUrl(): String {
        val now = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
        val week = now.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        val year = now.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR)
        val rev = refreshRevision
        return if (rev > 0) "$TILEJSON?w=${year}w${week}&r=$rev" else "$TILEJSON?w=${year}w${week}"
    }
    const val RAIL_BASE = "kite-rail-base"
    const val RAIL_FILTER = """["match",["get","class"],["rail","transit"],true,false]"""
    const val RAIL_WIDTH = """["interpolate",["linear"],["zoom"],9,1.3,13,2.4,17,4.4]"""
    fun railBasePaint(dark: Boolean) = if (dark) {
        """["match",["get","class"],"transit","#51D1C4","#AFA0F8"]"""
    } else {
        """["match",["get","class"],"transit","#087E78","#6751AE"]"""
    }

    const val HIKING = "kite-hiking"
    const val CYCLING = "kite-cycling"
    const val WALK_PATHS = "kite-walk-paths"
    const val BIKE_PATHS = "kite-bike-paths"

    const val HIKING_DETAIL = "kite-hiking-detail"
    const val CYCLING_DETAIL = "kite-cycling-detail"

    val outdoorPaths = mapOf(
        HIKING_DETAIL to """["all",["==",["geometry-type"],"LineString"],
            ["any",["==",["get","class"],"track"],["match",["get","subclass"],["path","footway","steps"],true,false]],
            ["!=",["get","foot"],"no"],["match",["get","access"],["private","no"],false,true]]""",
        CYCLING_DETAIL to """["all",["==",["geometry-type"],"LineString"],
            ["any",["==",["get","subclass"],"cycleway"],
                ["all",["match",["get","bicycle"],["yes","designated","permissive"],true,false],
                    ["any",["==",["get","class"],"track"],["match",["get","subclass"],["path","footway","bridleway"],true,false]]]],
            ["match",["get","bicycle"],["no","dismount"],false,true],["match",["get","access"],["private","no"],false,true]]""",
    )
    const val OUTDOOR_PATH_WIDTH = """["interpolate",["linear"],["zoom"],13.5,1.05,17,2.1,20,3.0]"""
    fun outdoorPathColor(id: String, dark: Boolean) = when (id) {
        CYCLING_DETAIL -> if (dark) "#7CD5F1" else "#267C9C"
        else -> if (dark) "#ACC49A" else "#617A55"
    }

    val trailLayers = mapOf(HIKING to "hiking", CYCLING to "cycling")
    fun trailBrightness(dark: Boolean) = if (dark) 0.42 else 0.0

    val pathLayers = mapOf(
        WALK_PATHS to ("""["all",["==",["geometry-type"],"LineString"],["match",["get","subclass"],["path","footway","steps"],true,false],["!=",["get","foot"],"no"],["!=",["get","access"],"private"]]""" to 0xFF188858),
        BIKE_PATHS to ("""["all",["==",["geometry-type"],"LineString"],["any",["==",["get","subclass"],"cycleway"],["==",["get","bicycle"],"designated"]],["!=",["get","access"],"private"]]""" to 0xFF3276C6),
    )
    const val ATTRIBUTION = "© OpenStreetMap contributors · Waymarked Trails, CC BY-SA 3.0"
    fun trailTile(kind: String) = "https://tile.waymarkedtrails.org/$kind/{z}/{x}/{y}.png"

    val detailIcons = linkedMapOf(
        "drinking_water" to "water", "water_point" to "water", "water_tap" to "water", "water_well" to "water",
        "parking" to "parking", "parking_entrance" to "parking", "parking_space" to "parking",
        "bench" to "bench", "shelter" to "shelter", "viewpoint" to "viewpoint", "picnic_site" to "picnic",
        "picnic_table" to "picnic", "camp_site" to "camp", "toilets" to "toilets", "shower" to "toilets",
        "bicycle_repair_station" to "bike-repair", "bicycle_parking" to "bike", "bicycle_rental" to "bike",
        "fuel" to "fuel", "charging_station" to "charging", "charging-station" to "charging",
        "cafe" to "coffee", "bakery" to "bakery", "fast_food" to "fastfood",
        "pub" to "bar", "bar" to "bar", "biergarten" to "bar", "ice_cream" to "dessert",
        "supermarket" to "supermarket", "convenience" to "shop", "mall" to "mall", "department_store" to "mall",
        "clothes" to "clothes", "shoes" to "clothes", "hardware" to "diy", "doityourself" to "diy",
        "electronics" to "electronics", "furniture" to "furniture", "books" to "book", "stationery" to "stationery",
        "car" to "car", "car_repair" to "repair", "car_wash" to "carwash",
        "hairdresser" to "salon", "beauty" to "salon", "florist" to "florist", "veterinary" to "pet",
        "laundry" to "laundry", "parcel_locker" to "parcel",
        "pharmacy" to "pharmacy", "hospital" to "health", "clinic" to "medical", "doctors" to "medical", "dentist" to "medical",
        "bus_stop" to "bus", "bus_station" to "bus", "station" to "train", "railway" to "train",
        "tram_stop" to "transit", "subway" to "transit",
        "museum" to "culture", "cinema" to "cinema", "theatre" to "theater", "castle" to "castle",
        "attraction" to "castle", "monument" to "castle", "place_of_worship" to "worship",
        "library" to "library", "school" to "education", "university" to "education",
        "college" to "education", "kindergarten" to "education",
        "swimming_pool" to "pool", "fitness_centre" to "gym", "sports_centre" to "sport", "stadium" to "sport",
        "playground" to "playground", "fire_station" to "fire", "police" to "police", "post_office" to "post",
        "townhall" to "civic", "courthouse" to "civic",
        "recycling" to "recycling", "waste_basket" to "waste", "atm" to "atm", "bank" to "bank",
        "fountain" to "fountain", "hotel" to "hotel", "guest_house" to "hotel", "hostel" to "hotel", "motel" to "hotel",
    )
    private val category = """["coalesce",["get","subclass"],["get","class"],""]"""
    private fun quote(value: String) = '"' + value + '"'
    private fun groupFor(field: String, otherwise: String): String =
        """["match",$field,${OpenPlaceGroup.entries.filter { it.tags.isNotEmpty() }.joinToString(",") { g ->
            g.tags.joinToString(",", "[", "]", transform = ::quote) + "," + quote(g.name)
        }},$otherwise]"""
    private val classField = """["coalesce",["get","class"],""]"""
    val group = groupFor(category, groupFor(classField, quote("MORE")))
    private val groupIcon = """["match",$group,${OpenPlaceGroup.entries.filter { it != OpenPlaceGroup.MORE }
        .joinToString(",") { quote(it.name) + "," + quote("open-${it.name.lowercase()}") }},"open-more"]"""
    val icon = """["match",$category,${detailIcons.entries.joinToString(",") { (tag, id) ->
        quote(tag) + "," + quote("open-$id")
    }},$groupIcon]"""
    private fun escapeJson(value: String): String {
        val out = StringBuilder(value.length + 8)
        for (ch in value) {
            when {
                ch == '\\' -> out.append("\\\\")
                ch == '"' -> out.append("\\\"")
                ch.code < 0x20 || ch == '\u2028' || ch == '\u2029' -> out.append(' ')
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    // Infrastructure tags are useful for explicit searches, but not as ambient destinations.
    private val clutterTags = setOf(
        "waste_basket", "waste_disposal", "waste_transfer_station", "recycling", "recycling_container",
        "farmland", "farmyard", "field", "meadow", "grass", "orchard", "allotments", "pitch",
        "parking_space", "parking_entrance", "bench", "post_box", "bollard", "fire_hydrant",
        "street_lamp", "tree", "utility_pole", "power_pole", "transformer", "crossing", "traffic_signals",
    )
    private val clutterLiteral = clutterTags.joinToString(",", "[", "]", transform = ::quote)
    private val categoryNoise = setOf("trash can", "garbage can", "rubbish bin", "waste bin",
        "recycling bin", "agricultural field", "pole", "louka", "odpadkovy kos", "kontejner na odpad",
        "lavicka", "parkovaci misto") + clutterTags.map { it.replace('_', ' ') }

    internal fun ambientDestination(place: Place): Boolean {
        val category = Place.fold(place.category.orEmpty()).replace('_', ' ').trim()
        return category !in categoryNoise && (category.isNotEmpty() || Place.fold(place.name).trim() !in categoryNoise)
    }

    fun filter(
        groups: Set<OpenPlaceGroup>,
        hiddenNames: Set<String> = emptySet(),
        browsing: Boolean = false,
        density: MapPoiDensity = MapPoiDensity.BALANCED,
        osmFillIn: Boolean = true,
    ): String {
        fun matches(values: Set<OpenPlaceGroup>): String {
            val names = values.joinToString(",") { '"' + it.name + '"' }
            return """["in",$group,["literal",[$names]]]"""
        }
        val selected = matches(groups)
        val enabled = if (!browsing) selected else {
            val useful = """["any",["!=",["coalesce",["get","name"],["get","name:cs"],["get","name:en"],""],""],["!=", $group,"MORE"]]"""
            """["all",["!",["in",$category,["literal",$clutterLiteral]]],["!",["in",$classField,["literal",$clutterLiteral]]],$useful,$selected]"""
        }
        val landmarks = """["in",$category,["literal",["theatre","museum","cinema","castle","attraction","monument","place_of_worship","library","townhall","gallery","arts_centre","stadium","zoo"]]]"""
        val facilities = matches(setOf(OpenPlaceGroup.WATER, OpenPlaceGroup.TOILETS))
        val closeFacilities = matches(setOf(OpenPlaceGroup.WATER, OpenPlaceGroup.TOILETS,
            OpenPlaceGroup.PARKING, OpenPlaceGroup.BIKE, OpenPlaceGroup.TRANSIT))
        fun show(rank: Int, more: String = "false") =
            """["any",["<=",["number",["get","rank"],["get","frank"],999],$rank],$more]"""
        // Vela-style strict per-block zoom-tiered OSM POI rank budgets: clean when zoomed out, rich when zoomed in.
        val budget = when {
            !browsing -> """["step",["zoom"],${show(1, landmarks)},13.5,${show(3, landmarks)},14.5,${show(6, landmarks)},15.5,${show(12, """["any",$landmarks,$facilities]""")},16.5,${show(24, """["any",$landmarks,$closeFacilities]""")},17.5,${show(48, closeFacilities)}]"""
            !osmFillIn -> """["step",["zoom"],${show(1, landmarks)},14.5,${show(2, landmarks)},15.5,${show(4, """["any",$landmarks,$facilities]""")},16.5,${show(8, """["any",$landmarks,$closeFacilities]""")},17.5,${show(18, closeFacilities)}]"""
            density == MapPoiDensity.LESS -> """["step",["zoom"],${show(1, landmarks)},15.0,${show(3, landmarks)},16.0,${show(6, """["any",$landmarks,$facilities]""")},17.0,${show(12, """["any",$landmarks,$closeFacilities]""")},18.0,true]"""
            density == MapPoiDensity.BALANCED -> """["step",["zoom"],${show(2, landmarks)},14.0,${show(4, landmarks)},15.0,${show(8, """["any",$landmarks,$facilities]""")},16.0,${show(16, """["any",$landmarks,$closeFacilities]""")},17.5,true]"""
            else -> """["step",["zoom"],${show(1, landmarks)},13.5,${show(3, landmarks)},14.5,${show(6, """["any",$landmarks,$facilities]""")},15.5,${show(12, """["any",$landmarks,$closeFacilities]""")},16.5,${show(20, closeFacilities)},17.5,true]"""
        }
        // Keep category and name expressions outside the zoom branches (one evaluation per feature).
        val base = """["all",$enabled,$budget]"""
        val suppress = hiddenNames.asSequence().map { it.trim().lowercase() }.filter { it.length >= 2 }.distinct().toList()
        if (suppress.isEmpty()) return base
        val lit = suppress.joinToString(",") { '"' + escapeJson(it) + '"' }
        // "match" compiles the labels once instead of scanning a list for each point and language.
        fun unmatched(key: String) = """["match",["downcase",["coalesce",["get","$key"],""]],[$lit],false,true]"""
        val notHidden = """["all",${unmatched("name")},${unmatched("name:cs")},${unmatched("name:en")}]"""
        return """["all",$base,$notHidden]"""
    }

    fun visibleGroups(model: AppModel): Set<OpenPlaceGroup> = when {
        model.hideMapPois -> emptySet()
        model.nav != null || model.cruise != null ->
            if (AppSettings.navigationPlaces && navigationUsesOsm()) AppSettings.navigationPlaceGroups else emptySet()
        model.transitGuidance == null && AppSettings.openMapPlaces && model.allowsAmbientPlaces ->
            AppSettings.openPlaceGroups
        else -> emptySet()
    }

    fun navigationUsesGoogle(): Boolean =
        !AppSettings.noGoogle && (AppSettings.navigationPlaceSource == NavigationPlaceSource.GOOGLE ||
            AppSettings.navigationPlaceSource == NavigationPlaceSource.BOTH)

    fun navigationUsesOsm(): Boolean =
        AppSettings.noGoogle || AppSettings.navigationPlaceSource == NavigationPlaceSource.OPENSTREETMAP ||
            AppSettings.navigationPlaceSource == NavigationPlaceSource.BOTH

    fun googleNavigationActive(model: AppModel): Boolean =
        (model.nav != null || model.cruise != null) && AppSettings.navigationPlaces &&
            AppSettings.navigationPlaceGroups.isNotEmpty() && navigationUsesGoogle()

    fun groupFor(place: Place): OpenPlaceGroup {
        val category = Place.fold(place.category.orEmpty()).replace('_', ' ')
        fun has(vararg labels: String) = labels.any(category::contains)
        return when {
            FuelPrices.isStation(place) || has("charging station", "fuel", "cerpaci stanice", "dobijeci stanice") -> OpenPlaceGroup.FUEL
            has("parking", "car park", "parkoviste") -> if (has("bicycle", "bike", "kol")) OpenPlaceGroup.BIKE else OpenPlaceGroup.PARKING
            has("toilet", "restroom", "toalety") -> OpenPlaceGroup.TOILETS
            has("drinking water", "water fountain", "pitna voda", "pitko") -> OpenPlaceGroup.WATER
            has("restaurant", "cafe", "coffee", "fast food", " pub", "restaurace", "kavarna", "obcerstveni") || category in setOf("bar", "pub") -> OpenPlaceGroup.FOOD
            has("pharmacy", "hospital", "clinic", "doctor", "dentist", "medical", "lekarna", "nemocnice", "ordinace") -> OpenPlaceGroup.MEDICAL
            has("station", "transit stop", "bus stop", "zastavka", "nadrazi") -> OpenPlaceGroup.TRANSIT
            has("bicycle", "bike") -> OpenPlaceGroup.BIKE
            has("park", "viewpoint", "camping", "scenic") -> OpenPlaceGroup.OUTDOORS
            has("store", "shop", "supermarket", "bakery", "mall", "market", "potraviny", "obchod", "nakupni centrum", "pekarna") -> OpenPlaceGroup.SHOP
            else -> OpenPlaceGroup.MORE
        }
    }

    private val googleQueries = mapOf(
        OpenPlaceGroup.WATER to "drinking water", OpenPlaceGroup.PARKING to "parking",
        OpenPlaceGroup.TOILETS to "public toilets", OpenPlaceGroup.BIKE to "bicycle parking",
        OpenPlaceGroup.OUTDOORS to "parks and viewpoints", OpenPlaceGroup.FOOD to "restaurants and cafes",
        OpenPlaceGroup.SHOP to "shops",
        OpenPlaceGroup.MEDICAL to "pharmacies and clinics", OpenPlaceGroup.TRANSIT to "bus stops",
        OpenPlaceGroup.MORE to "places",
    )

    fun navigationGoogleQueries(): List<String> =
        OpenPlaceGroup.entries.filter { it in AppSettings.navigationPlaceGroups }.flatMap { group ->
            if (group == OpenPlaceGroup.FUEL) listOf("gas stations", "EV charging stations") else listOfNotNull(googleQueries[group])
        }

    fun title(name: String?, subclass: String?, klass: String?): String =
        name?.takeIf { it.isNotBlank() } ?: (subclass ?: klass ?: "place").replace('_', ' ').replaceFirstChar(Char::titlecase)
}
