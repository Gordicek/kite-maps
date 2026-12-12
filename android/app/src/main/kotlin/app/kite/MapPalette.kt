package app.kite

enum class MapColor(val label: String, val styleKey: String?) {
    LAND("Land", "colorLand"),
    WATER("Water", "colorWater"),
    PARKS("Parks", "colorGreenspace"),
    BUILDINGS("Buildings", "colorBuildings"),
    STREETS("Streets", "colorRoads"),
    HIGHWAYS("Highways", "colorMotorways"),
    ROUTE("Route", null),
}

data class MapPalette(val colors: List<String>, val horizon: Boolean = false) {
    internal fun wasFixedExpressive(): Boolean = this == oldExpressiveDay || this == oldExpressiveNight

    internal fun updatedPreset(): MapPalette = originalPresets[this] ?: this

    /** Display tone for 2D previews, swatches, and fallback styles (maps Horizon LUT inputs to their post-LUT night look). */
    internal fun previewColor(field: MapColor, dark: Boolean): String {
        if (!dark || !horizon || this[field] != horizonNight[field]) return this[field]
        return when (field) {
            MapColor.LAND -> mixMapColor("#141B26", this[field], 0.24)
            MapColor.BUILDINGS -> mixMapColor("#1F2837", this[field], 0.24)
            else -> this[field]
        }
    }

    /** Liberty paints flat fills. Standard applies lighting to the same style inputs.
     * Calibrate only untouched preset fields so a custom color always survives an engine change. */
    internal fun libreColor(field: MapColor, dark: Boolean): String {
        val raw = this[field]
        if (field == MapColor.ROUTE || raw == "#000000" || presets(dark).values.none { it[field] == raw }) return raw
        if (dark && horizon && raw == horizonNight[field]) return when (field) {
            MapColor.LAND -> "#19212D"
            MapColor.BUILDINGS -> "#2C3142"
            MapColor.PARKS -> "#253933"
            MapColor.STREETS -> "#505969"
            else -> raw
        }
        return when (field) {
            MapColor.LAND -> mixMapColor(raw, if (dark) "#141B27" else "#F9F9F7", 0.18)
            MapColor.BUILDINGS -> mixMapColor(raw, if (dark) "#293141" else "#E7E5E4", 0.25)
            MapColor.STREETS, MapColor.HIGHWAYS -> mixMapColor(raw, if (dark) "#8C96AA" else "#FFFFFF", 0.1)
            else -> raw
        }
    }

    /** Calibrated surface albedo sent to Mapbox Standard so night lighting never crushes custom or Expressive dark palettes to black. */
    internal fun mapboxColor(field: MapColor, dark: Boolean): String {
        val raw = this[field]
        if (!dark || horizon || field == MapColor.ROUTE || raw == "#000000") return raw
        return calibrateNightAlbedo(field, raw)
    }

    internal fun sideStreetLabel(dark: Boolean): Pair<String, String> {
        val ink = mixMapColor(if (dark) "#FFFFFF" else "#162032", this[MapColor.ROUTE], 0.18)
        val halo = mixMapColor(if (dark) "#0C1422" else "#FFFFFF", this[MapColor.STREETS], 0.16)
        return ink to halo
    }

    fun encode(): String = (if (horizon) "horizon," else "") + colors.joinToString(",")

    operator fun get(field: MapColor): String = colors[field.ordinal]

    fun change(field: MapColor, color: String): MapPalette = copy(colors = colors.mapIndexed { index, old ->
        if (index == field.ordinal) color else old
    })

    companion object {
        private val colorPattern = Regex("#[0-9A-Fa-f]{6}")
        fun isColor(s: String) = colorPattern.matches(s)
        fun decode(s: String?): MapPalette? {
            val horizon = s?.startsWith("horizon,") == true
            val colors = s?.removePrefix("horizon,")?.split(',') ?: return null
            return if (colors.size == MapColor.entries.size && colors.all(::isColor)) MapPalette(colors, horizon) else null
        }
        private fun palette(vararg colors: String) = MapPalette(colors.map { "#$it" })
        private fun horizonPalette(vararg colors: String) = MapPalette(colors.map { "#$it" }, horizon = true)
        private val oldExpressiveDay = palette("FAF2F9", "ABD2EA", "C5DCCB", "DED2E5", "FFFBFF", "E6BAF8", "6D3AB4")
        private val oldExpressiveNight = palette("2D2439", "152C48", "2C463D", "776484", "69607D", "946CB3", "D8BAFF")
        private val classicDay = palette("F0EEE7", "A3CFE1", "BED7B5", "D9D3CB", "FFFFFF", "EFC581", "079A9A")
        // These are the original Standard inputs. The existing Mapbox Horizon LUT supplies their crisp night fields & 3D buildings.
        val horizonNight = horizonPalette("9FABBD", "183041", "243832", "EEF4FF", "454F60", "6F7787", "60D6CC")
        // Runtime-compatible non-LUT night palette used solely for quick daytime-to-tunnel transitions.
        val tunnelNight = palette("141F2A", "133553", "243F3C", "263A50", "4B6580", "7490B8", "75D5FF")

        val day = linkedMapOf(
            "Kite Standard" to classicDay,
            "Meadow" to palette("F1EEE4", "9ACBD8", "BCD5A4", "D7C9B5", "FFFEF5", "E6B66D", "126958"),
            "Alpine" to palette("E5EBF1", "95BFDF", "B6D4CA", "C5D0DD", "FFFFFF", "B6B1DE", "3651AE"),
            "Twilight" to palette("EEEBF3", "A4CEE5", "BDDACD", "D5CADF", "FFFDFE", "DCB7DD", "754FAD"),
            "Coast" to palette("EBEEE9", "87C8D6", "C6DBB1", "CED4CD", "FBFDFF", "A4C8E6", "145886"),
            "Ember" to palette("F1E9DE", "A9CAD9", "C9D6B3", "D7C5B6", "FFFDF6", "E5B48C", "A3462B"),
        )
        // Classic "Kite Standard" keeps the original Horizon LUT look. All other dark themes store clean
        // final screen tones for previews & OpenFreeMap, while mapboxColor() calibrates them into Standard's high-albedo night band.
        val night = linkedMapOf(
            "Kite Standard" to horizonNight,
            "Afterglow" to palette("242A33", "184062", "225438", "394252", "495569", "6B7E9E", "5EEAD4"),
            "Moonlit" to palette("1C2B45", "134272", "1F5442", "2F4770", "3E5D8F", "648FD4", "7DD3FC"),
            "Midnight" to palette("142038", "0E3664", "1A4B3C", "243961", "324E80", "527BC4", "6EB5FF"),
            "Twilight" to palette("29203E", "1B3F66", "235240", "423666", "544680", "846EC4", "C4B5FD"),
            "Emerald" to palette("1A2E2A", "124656", "1E5C3B", "2B4C45", "3C665D", "5A9989", "34D399"),
            "Ember" to palette("2F2420", "1A405A", "2C5634", "4A3A33", "614D44", "9C735B", "FDBA74"),
        )

        private val originalPresets = mapOf(
            palette("F3EEE2", "A5CCD1", "B0CBA4", "D7C8B5", "FFF8E8", "E7B477", "197665") to day.getValue("Meadow"),
            palette("EDF0F4", "A0C4E8", "BBD2CC", "D3DBE7", "FFFFFF", "C6BBED", "4763C7") to day.getValue("Alpine"),
            palette("22272F", "15324B", "224634", "333B46", "3D4756", "58667A", "5EEAD4") to night.getValue("Afterglow"),
            palette("1C2638", "123456", "1F443A", "2C3A52", "374A68", "55719C", "7DD3FC") to night.getValue("Moonlit"),
            palette("182233", "102E52", "1C4036", "27354D", "334663", "4D6994", "6EB5FF") to night.getValue("Midnight"),
            palette("232133", "183350", "23443A", "35324C", "444061", "655E8C", "C4B5FD") to night.getValue("Twilight"),
            palette("1A2726", "123642", "204D36", "293C39", "37504B", "4F746C", "34D399") to night.getValue("Emerald"),
            palette("282423", "173347", "2A4730", "3A3432", "4B4340", "705E54", "FDBA74") to night.getValue("Ember"),
            horizonPalette("9AA2AE", "162B3A", "21362E", "E9EEF5", "464D58", "6B7584", "5EEAD4") to night.getValue("Afterglow"),
            horizonPalette("A4B2C7", "15344E", "243C38", "F2F7FF", "4B5A70", "768AA8", "7DD3FC") to night.getValue("Moonlit"),
            horizonPalette("8FA1BE", "102A46", "1E3635", "DFE9FF", "3E4D66", "5E769E", "6EB5FF") to night.getValue("Midnight"),
            horizonPalette("A0A0BD", "182C46", "243636", "EDEAFD", "4A4A66", "766E96", "C4B5FD") to night.getValue("Twilight"),
            horizonPalette("96ADA8", "12313B", "1F3E30", "E6F5F0", "3F5450", "5E8278", "34D399") to night.getValue("Emerald"),
            horizonPalette("ADA6A2", "1B2F3D", "2A3A2E", "F6F0EB", "544D4A", "877063", "FDBA74") to night.getValue("Ember"),
            palette("252C37", "19435E", "2E5843", "343F50", "4D5D73", "7B93B5", "5EEAD4") to night.getValue("Afterglow"),
            palette("222D3F", "18466E", "2A5848", "31405A", "4E6485", "82A1CC", "7DD3FC") to night.getValue("Moonlit"),
            palette("1F293B", "163F69", "285446", "2E3D57", "485F82", "7597C9", "6EB5FF") to night.getValue("Midnight"),
            palette("28263A", "1E4163", "305647", "3A3754", "59547A", "8F83BA", "C4B5FD") to night.getValue("Twilight"),
            palette("202E2C", "174654", "2D6145", "2E423F", "496862", "74A396", "34D399") to night.getValue("Emerald"),
            palette("2C2827", "1D4157", "36593F", "3F3937", "615652", "9E806E", "FDBA74") to night.getValue("Ember"),
            palette("11141B", "183041", "243832", "242C39", "454F60", "6F7787", "60D6CC") to night.getValue("Afterglow"),
            palette("19212C", "19394C", "263F37", "303D50", "52647A", "74859D", "6FE6CC") to night.getValue("Afterglow"),
            palette("12151B", "0F2438", "162823", "1D232E", "374254", "556A8A", "67D8FF") to night.getValue("Afterglow"),
            palette("6C7F9C", "294363", "465C59", "C5CCE9", "70839C", "9C81B3", "67E5CB") to night.getValue("Moonlit"),
            palette("1C253B", "193B61", "334741", "394663", "5B6E8C", "8A81AA", "B5DFFF") to night.getValue("Moonlit"),
            palette("101521", "0D2442", "152A2A", "1B2438", "334461", "546F9E", "8AB4F8") to night.getValue("Moonlit"),
            palette("202B40", "132943", "24483F", "39445A", "48556E", "77658C", "57DDCA") to night.getValue("Twilight"),
            palette("222439", "193C54", "294943", "3D3F59", "5E627F", "8E79A9", "83EADA") to night.getValue("Twilight"),
            palette("15131C", "14233B", "1A2A26", "221F2F", "3C3752", "63598A", "CBB2FF") to night.getValue("Twilight"),
            palette("172330", "101F3D", "263D41", "2A3C56", "394E65", "576F9D", "75CFFF") to night.getValue("Midnight"),
            palette("141F2A", "133553", "243F3C", "263A50", "4B6580", "7490B8", "75D5FF") to night.getValue("Midnight"),
            palette("0F1716", "0D2733", "163128", "1B2825", "30453E", "4B7366", "6CE5C6") to night.getValue("Emerald"),
            palette("090B0E", "0B1C2F", "10221C", "161B24", "2D3645", "4B607D", "5EEAD4") to night.getValue("Afterglow"),
            palette("302A35", "202635", "344841", "4E4048", "5C4B57", "946D5F", "FFC190") to night.getValue("Ember"),
            palette("272329", "29374B", "364539", "433740", "675B65", "9B7868", "FFC48F") to night.getValue("Ember"),
            palette("171413", "152635", "1E2B22", "25201E", "413935", "755A49", "FFB58A") to night.getValue("Ember"),
        )
        const val EXPRESSIVE_LABEL = "Material 3 Expressive"

        fun presets(dark: Boolean, wallpaper: MapPalette? = null): Map<String, MapPalette> {
            val base = if (dark) night else day
            return if (wallpaper == null) base else base + (EXPRESSIVE_LABEL to wallpaper)
        }

        fun default(dark: Boolean) = if (dark) horizonNight else classicDay
    }
}

internal fun mixMapColor(a: String, b: String, fraction: Double): String {
    val first = a.substring(1).toInt(16)
    val second = b.substring(1).toInt(16)
    val value = listOf(16, 8, 0).fold(0) { total, shift ->
        val channel = ((first shr shift and 255) * (1 - fraction) + (second shr shift and 255) * fraction + 0.5).toInt()
        total or (channel shl shift)
    }
    return "#" + value.toString(16).padStart(6, '0').uppercase(java.util.Locale.ROOT)
}

internal fun hexHslLightness(hex: String): Double {
    val v = hex.removePrefix("#").toInt(16)
    val r = ((v shr 16) and 255) / 255.0
    val g = ((v shr 8) and 255) / 255.0
    val b = (v and 255) / 255.0
    return (maxOf(r, g, b) + minOf(r, g, b)) / 2.0
}

private fun calibrateNightAlbedo(field: MapColor, hex: String): String {
    val v = hex.removePrefix("#").toInt(16)
    val r = ((v shr 16) and 255) / 255.0
    val g = ((v shr 8) and 255) / 255.0
    val b = (v and 255) / 255.0
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val l = (max + min) / 2.0
    val d = max - min
    var h = 0.0
    val s = if (d < 1e-6) 0.0 else d / (1.0 - kotlin.math.abs(2.0 * l - 1.0))
    if (d >= 1e-6) {
        h = when (max) {
            r -> ((g - b) / d) + (if (g < b) 6.0 else 0.0)
            g -> (b - r) / d + 2.0
            else -> (r - g) / d + 4.0
        } / 6.0
    }
    val (baseL, refL, slope, minL, maxL, sScale, minS, maxS) = when (field) {
        MapColor.LAND -> listOf(0.68, 0.16, 0.55, 0.58, 0.78, 0.95, 0.06, 0.36)
        MapColor.WATER -> listOf(0.49, 0.22, 0.45, 0.40, 0.60, 0.95, 0.38, 0.70)
        MapColor.PARKS -> listOf(0.60, 0.23, 0.45, 0.50, 0.70, 0.92, 0.30, 0.52)
        MapColor.BUILDINGS -> listOf(0.91, 0.26, 0.35, 0.84, 0.96, 0.95, 0.14, 0.72)
        MapColor.STREETS -> listOf(0.81, 0.33, 0.40, 0.73, 0.89, 0.92, 0.10, 0.38)
        MapColor.HIGHWAYS -> listOf(0.85, 0.46, 0.35, 0.77, 0.93, 0.98, 0.22, 0.76)
        MapColor.ROUTE -> return hex
    }
    val newL = (baseL + (l - refL) * slope).coerceIn(minL, maxL)
    val newS = if (s > 0.02) (s * sScale).coerceIn(minS, maxS) else 0.0
    val c = (1.0 - kotlin.math.abs(2.0 * newL - 1.0)) * newS
    val x = c * (1.0 - kotlin.math.abs((h * 6.0) % 2.0 - 1.0))
    val m = newL - c / 2.0
    val (r1, g1, b1) = when ((h * 6.0).toInt().coerceIn(0, 5)) {
        0 -> Triple(c, x, 0.0)
        1 -> Triple(x, c, 0.0)
        2 -> Triple(0.0, c, x)
        3 -> Triple(0.0, x, c)
        4 -> Triple(x, 0.0, c)
        else -> Triple(c, 0.0, x)
    }
    val ri = ((r1 + m) * 255.0 + 0.5).toInt().coerceIn(0, 255)
    val gi = ((g1 + m) * 255.0 + 0.5).toInt().coerceIn(0, 255)
    val bi = ((b1 + m) * 255.0 + 0.5).toInt().coerceIn(0, 255)
    val rgb = (ri shl 16) or (gi shl 8) or bi
    return "#" + rgb.toString(16).padStart(6, '0').uppercase(java.util.Locale.ROOT)
}

private operator fun List<Double>.component6() = this[5]
private operator fun List<Double>.component7() = this[6]
private operator fun List<Double>.component8() = this[7]

internal fun indoorFill(dark: Boolean) = if (dark) {
    """["case",["==",["get","picked"],true],"#285D57",["match",["get","kind"],"footprint","#161B23","level","#171C25","corridor","#2B3441","toilets","#303651","#242C39"]]"""
} else {
    """["case",["==",["get","picked"],true],"#B1DEDB",["match",["get","kind"],"footprint","#F4F2EF","level","#F4F2EF","corridor","#FFFFFF","toilets","#D9DEF6","#E1EBEA"]]"""
}
