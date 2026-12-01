package app.kite

/** A standalone basemap puts the imagery below every overlay without another opaque basemap. */
internal object SatelliteStyle {
    const val URL = "https://services.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer"
    private const val ESRI_TILES = "$URL/tile/{z}/{y}/{x}?blankTile=false"
    private const val GOOGLE_HD_TILES = "https://mt1.google.com/vt/lyrs=s&x={x}&y={y}&z={z}"
    private const val CUZK_TILES = "https://ags.cuzk.cz/arcgis1/rest/services/ORTOFOTO_WM/MapServer/tile/{z}/{y}/{x}"
    const val CREDIT = "Imagery © Esri, Vantor, Earthstar Geographics and the GIS User Community"

    fun json(mapbox: Boolean, source: SatelliteSource = SatelliteSource.ESRI): String {
        val glyphs = if (mapbox) "mapbox://fonts/mapbox/{fontstack}/{range}.pbf"
            else "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"
        val slots = if (mapbox) """,""" + listOf("bottom", "middle", "top").joinToString(",") {
            """{"id":"$it","type":"slot"}"""
        } else ""
        val sources = when (source) {
            SatelliteSource.GOOGLE_HD -> """"kite-imagery":{"type":"raster","tiles":["$GOOGLE_HD_TILES"],"tileSize":256,"maxzoom":21,"attribution":"© Google"}"""
            SatelliteSource.CUZK_CZ -> """"kite-imagery":{"type":"raster","tiles":["$GOOGLE_HD_TILES"],"tileSize":256,"maxzoom":21,"attribution":"© Google"},"kite-imagery-cuzk":{"type":"raster","tiles":["$CUZK_TILES"],"tileSize":256,"minzoom":6,"maxzoom":20,"bounds":[12.09,48.55,18.87,51.06],"attribution":"Ortofoto © ČÚZK"}"""
            SatelliteSource.ESRI -> """"kite-imagery":{"type":"raster","tiles":["$ESRI_TILES"],"tileSize":256,"maxzoom":21,"attribution":"$CREDIT"}"""
        }
        val layers = when (source) {
            SatelliteSource.CUZK_CZ -> """
                {"id":"kite-imagery-background","type":"background","paint":{"background-color":"#222B2B"}},
                {"id":"kite-imagery","type":"raster","source":"kite-imagery","paint":{"raster-fade-duration":90}},
                {"id":"kite-imagery-cuzk","type":"raster","source":"kite-imagery-cuzk","paint":{"raster-fade-duration":90}}
            """.trimIndent()
            else -> """
                {"id":"kite-imagery-background","type":"background","paint":{"background-color":"#222B2B"}},
                {"id":"kite-imagery","type":"raster","source":"kite-imagery","paint":{"raster-fade-duration":90}}
            """.trimIndent()
        }
        return """{
            "version":8,
            "glyphs":"$glyphs",
            "sources":{$sources},
            "layers":[
                $layers
                $slots
            ]
        }""".trimIndent()
    }
}
