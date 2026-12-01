package app.kite.core

/** Quick-switch driving profiles affecting highway/toll rules and ETA realism. */
enum class VehicleProfile(val en: String, val cs: String, val shortEn: String, val shortCs: String) {
    CAR_VIGNETTE("Car · Vignette", "Auto · Známka", "Car", "Auto"),
    CAR_NO_HIGHWAYS("No highways", "Bez dálnic", "No hwy", "Bez dálnic"),
    CAR_NO_TOLLS("No tolls", "Bez mýta", "Toll-free", "Bez mýta"),
    VAN("Van", "Dodávka", "Van", "Dodávka"),
    MOTORCYCLE("Motorcycle", "Motorka", "Moto", "Motorka");

    val etaFactor: Double
        get() = when (this) {
            VAN -> 1.08
            MOTORCYCLE -> 0.97
            else -> 1.0
        }

    companion object {
        fun of(name: String?): VehicleProfile =
            entries.firstOrNull { it.name == name } ?: CAR_VIGNETTE
    }
}

/**
 * European countries with highway vignettes or motorway tolls.
 * Bounding boxes are ordered by priority so smaller countries win in border overlaps.
 */
enum class VignetteCountry(
    val code: String,
    val flag: String,
    val en: String,
    val cs: String,
    val requiresCarToll: Boolean,
    val motorcycleFree: Boolean,
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
) {
    SI("SI", "🇸🇮", "Slovenia", "Slovinsko", true, false, 45.42, 46.88, 13.38, 16.61),
    CH("CH", "🇨🇭", "Switzerland", "Švýcarsko", true, false, 45.82, 47.81, 5.96, 10.49),
    SK("SK", "🇸🇰", "Slovakia", "Slovensko", true, true, 47.73, 49.61, 16.84, 22.56),
    CZ("CZ", "🇨🇿", "Czechia", "Česko", true, true, 48.55, 51.06, 12.09, 18.86),
    AT("AT", "🇦🇹", "Austria", "Rakousko", true, false, 46.37, 49.02, 9.53, 17.16),
    HU("HU", "🇭🇺", "Hungary", "Maďarsko", true, false, 45.74, 48.58, 16.11, 22.90),
    HR("HR", "🇭🇷", "Croatia", "Chorvatsko", true, false, 42.39, 46.55, 13.49, 19.45),
    DE("DE", "🇩🇪", "Germany", "Německo", false, true, 47.27, 55.06, 5.87, 15.04),
    PL("PL", "🇵🇱", "Poland", "Polsko", true, false, 49.00, 54.84, 14.12, 24.15),
    IT("IT", "🇮🇹", "Italy", "Itálie", true, false, 36.65, 47.09, 6.62, 18.52),
    FR("FR", "🇫🇷", "France", "Francie", true, false, 42.33, 51.09, -4.80, 8.23);

    fun contains(p: LatLng): Boolean =
        p.lat in minLat..maxLat && p.lng in minLng..maxLng

    companion object {
        val tollCountries: List<VignetteCountry> = entries.filter { it.requiresCarToll }

        fun at(p: LatLng): VignetteCountry? {
            // Refine key Czech/Austria/Slovakia/Germany/Poland borders so border cities classify accurately.
            if (p.lat in 48.55..51.06 && p.lng in 12.09..18.86) {
                val likelyCzech = when {
                    p.lat > 50.6 && p.lng > 16.5 -> false // Poland (Lower Silesia)
                    p.lat < 48.75 && p.lng < 13.8 -> false // Bavaria/Upper Austria
                    p.lat < 48.80 && p.lng in 14.8..16.95 -> p.lat > 48.72 // South Moravia vs Weinviertel
                    p.lng > 17.95 && p.lat < 49.35 -> false // Western Slovakia
                    else -> true
                }
                if (likelyCzech) return CZ
            }
            return entries.firstOrNull { it.contains(p) }
        }
    }
}

/** Searchable global/European country entry for user-selected highway vignettes & toll passes. */
data class CountryTollEntry(
    val code: String,
    val flag: String,
    val en: String,
    val cs: String,
    val requiresCarToll: Boolean = true,
    val motorcycleFree: Boolean = false,
)

object CountryTollCatalog {
    val featured: List<CountryTollEntry> = VignetteCountry.tollCountries.map {
        CountryTollEntry(it.code, it.flag, it.en, it.cs, it.requiresCarToll, it.motorcycleFree)
    }

    private val extras: List<CountryTollEntry> = listOf(
        CountryTollEntry("DE", "🇩🇪", "Germany", "Německo", requiresCarToll = false, motorcycleFree = true),
        CountryTollEntry("BG", "🇧🇬", "Bulgaria", "Bulharsko"),
        CountryTollEntry("RO", "🇷🇴", "Romania", "Rumunsko"),
        CountryTollEntry("RS", "🇷🇸", "Serbia", "Srbsko"),
        CountryTollEntry("GR", "🇬🇷", "Greece", "Řecko"),
        CountryTollEntry("ES", "🇪🇸", "Spain", "Španělsko"),
        CountryTollEntry("PT", "🇵🇹", "Portugal", "Portugalsko"),
        CountryTollEntry("NO", "🇳🇴", "Norway", "Norsko"),
        CountryTollEntry("SE", "🇸🇪", "Sweden", "Švédsko"),
        CountryTollEntry("DK", "🇩🇰", "Denmark", "Dánsko"),
        CountryTollEntry("BA", "🇧🇦", "Bosnia and Herzegovina", "Bosna a Hercegovina"),
        CountryTollEntry("ME", "🇲🇪", "Montenegro", "Černá Hora"),
        CountryTollEntry("AL", "🇦🇱", "Albania", "Albánie"),
        CountryTollEntry("MK", "🇲🇰", "North Macedonia", "Severní Makedonie"),
        CountryTollEntry("TR", "🇹🇷", "Turkey", "Turecko"),
        CountryTollEntry("GB", "🇬🇧", "United Kingdom", "Velká Británie"),
        CountryTollEntry("IE", "🇮🇪", "Ireland", "Irsko"),
        CountryTollEntry("BE", "🇧🇪", "Belgium", "Belgie", requiresCarToll = false),
        CountryTollEntry("NL", "🇳🇱", "Netherlands", "Nizozemsko", requiresCarToll = false),
        CountryTollEntry("LU", "🇱🇺", "Luxembourg", "Lucembursko", requiresCarToll = false),
        CountryTollEntry("MD", "🇲🇩", "Moldova", "Moldavsko"),
        CountryTollEntry("LT", "🇱🇹", "Lithuania", "Litva"),
        CountryTollEntry("LV", "🇱🇻", "Latvia", "Lotyšsko"),
        CountryTollEntry("EE", "🇪🇪", "Estonia", "Estonsko", requiresCarToll = false),
        CountryTollEntry("FI", "🇫🇮", "Finland", "Finsko", requiresCarToll = false),
        CountryTollEntry("UA", "🇺🇦", "Ukraine", "Ukrajina", requiresCarToll = false),
        CountryTollEntry("MT", "🇲🇹", "Malta", "Malta", requiresCarToll = false),
        CountryTollEntry("CY", "🇨🇾", "Cyprus", "Kypr", requiresCarToll = false),
        CountryTollEntry("IS", "🇮🇸", "Iceland", "Island"),
        CountryTollEntry("BY", "🇧🇾", "Belarus", "Bělorusko"),
        CountryTollEntry("US", "🇺🇸", "United States", "USA"),
        CountryTollEntry("CA", "🇨🇦", "Canada", "Kanada"),
        CountryTollEntry("JP", "🇯🇵", "Japan", "Japonsko"),
        CountryTollEntry("AU", "🇦🇺", "Australia", "Austrálie"),
    )

    val all: List<CountryTollEntry> = featured + extras

    private val mapByCode: Map<String, CountryTollEntry> = all.associateBy { it.code }

    fun byCode(code: String): CountryTollEntry? = mapByCode[code.uppercase()]

    private fun normalize(text: String): String =
        java.text.Normalizer.normalize(text.trim().lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")

    fun search(query: String, excludeCodes: Set<String> = emptySet()): List<CountryTollEntry> {
        val needle = normalize(query)
        if (needle.isEmpty()) return emptyList()
        return all.filter { entry ->
            entry.code !in excludeCodes && (
                normalize(entry.cs).contains(needle) ||
                    normalize(entry.en).contains(needle) ||
                    entry.code.lowercase() == needle
                )
        }.sortedByDescending { entry ->
            when {
                entry.code.lowercase() == needle -> 3
                normalize(entry.cs).startsWith(needle) || normalize(entry.en).startsWith(needle) -> 2
                else -> 1
            }
        }
    }
}

object VehicleProfiles {
    data class EffectiveRouting(
        val avoidHighways: Boolean,
        val avoidTolls: Boolean,
        val missingVignettes: List<VignetteCountry>,
        val touchedCountries: List<VignetteCountry>,
        val etaFactor: Double,
    )

    /** Detects all countries along the polyline/waypoints (sampling every ~40 km across segments). */
    fun detectCountries(points: List<LatLng>): List<VignetteCountry> {
        if (points.isEmpty()) return emptyList()
        val found = LinkedHashSet<VignetteCountry>()
        fun sample(p: LatLng) { VignetteCountry.at(p)?.let(found::add) }
        sample(points.first())
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val dist = a.distanceTo(b)
            val steps = (dist / 40_000.0).toInt().coerceIn(1, 20)
            for (s in 1..steps) {
                val t = s.toDouble() / steps
                sample(LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t))
            }
        }
        return found.toList()
    }

    /**
     * Combines the active [VehicleProfile], user's owned country vignettes, manual toggles, and
     * route waypoints into concrete routing flags.
     */
    fun resolve(
        profile: VehicleProfile,
        ownedVignettes: Set<String>,
        autoCountryVignette: Boolean,
        points: List<LatLng>,
        manualAvoidHighways: Boolean,
        manualAvoidTolls: Boolean,
    ): EffectiveRouting {
        val touched = detectCountries(points)
        val missing = if (autoCountryVignette) {
            touched.filter { c ->
                c.requiresCarToll &&
                    c.code !in ownedVignettes &&
                    !(profile == VehicleProfile.MOTORCYCLE && c.motorcycleFree)
            }
        } else emptyList()

        val avoidHighways = when (profile) {
            VehicleProfile.CAR_NO_HIGHWAYS -> true
            else -> manualAvoidHighways
        }
        val avoidTolls = when (profile) {
            VehicleProfile.CAR_NO_HIGHWAYS, VehicleProfile.CAR_NO_TOLLS -> true
            else -> manualAvoidTolls || missing.isNotEmpty()
        }
        return EffectiveRouting(
            avoidHighways = avoidHighways,
            avoidTolls = avoidTolls,
            missingVignettes = missing,
            touchedCountries = touched,
            etaFactor = profile.etaFactor,
        )
    }

    /** Applies a subtle vehicle speed multiplier (e.g. Van ~1.08× on routes > 6 km). */
    fun adjustForVehicle(routes: List<Route>, profile: VehicleProfile): List<Route> {
        val factor = profile.etaFactor
        if (factor == 1.0) return routes
        return routes.map { r ->
            if (r.mode != TravelMode.DRIVE || r.distanceMeters < 3_000.0) r
            else r.copy(
                typicalSeconds = r.typicalSeconds * factor,
                trafficSeconds = r.trafficSeconds?.let { it * factor },
            )
        }
    }
}
