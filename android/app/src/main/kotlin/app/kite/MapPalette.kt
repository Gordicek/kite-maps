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
        if (!dark || !horizon) return this[field]
        return when (field) {
            MapColor.LAND -> mixMapColor("#141B26", this[field], 0.24)
            MapColor.BUILDINGS -> mixMapColor("#1F2837", this[field], 0.24)
            else -> this[field]
        }
    }

    /** Standard applies its night lighting after reading the import colors. */
    internal fun mapboxColor(field: MapColor, dark: Boolean): String = this[field]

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
        // Classic "Kite Standard" keeps the original Horizon LUT look. All other dark themes use calm,
        // deep night palettes calibrated to Mapbox Standard night lighting with crisp green parks and high text contrast.
        val night = linkedMapOf(
            "Kite Standard" to horizonNight,
            "Afterglow" to palette("22272F", "15324B", "224634", "333B46", "3D4756", "58667A", "5EEAD4"),
            "Moonlit" to palette("1C2638", "123456", "1F443A", "2C3A52", "374A68", "55719C", "7DD3FC"),
            "Midnight" to palette("182233", "102E52", "1C4036", "27354D", "334663", "4D6994", "6EB5FF"),
            "Twilight" to palette("232133", "183350", "23443A", "35324C", "444061", "655E8C", "C4B5FD"),
            "Emerald" to palette("1A2726", "123642", "204D36", "293C39", "37504B", "4F746C", "34D399"),
            "Ember" to palette("282423", "173347", "2A4730", "3A3432", "4B4340", "705E54", "FDBA74"),
        )

        private val originalPresets = mapOf(
            palette("F3EEE2", "A5CCD1", "B0CBA4", "D7C8B5", "FFF8E8", "E7B477", "197665") to day.getValue("Meadow"),
            palette("EDF0F4", "A0C4E8", "BBD2CC", "D3DBE7", "FFFFFF", "C6BBED", "4763C7") to day.getValue("Alpine"),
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

internal fun indoorFill(dark: Boolean) = if (dark) {
    """["case",["==",["get","picked"],true],"#285D57",["match",["get","kind"],"footprint","#161B23","level","#171C25","corridor","#2B3441","toilets","#303651","#242C39"]]"""
} else {
    """["case",["==",["get","picked"],true],"#B1DEDB",["match",["get","kind"],"footprint","#F4F2EF","level","#F4F2EF","corridor","#FFFFFF","toilets","#D9DEF6","#E1EBEA"]]"""
}
