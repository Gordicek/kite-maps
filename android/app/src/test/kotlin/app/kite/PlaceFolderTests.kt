package app.kite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceFolderTests {
    @Test
    fun placeFolderSerializationRoundTripsColorAndVisibility() {
        val folder = PlaceFolder(
            name = "Malta Trip",
            members = setOf("p1", "p2"),
            id = "f-malta",
            colorHex = "#7C3AED",
            showOnMap = false,
        )
        val restored = PlaceFolder.fromMap(folder.toMap())
        assertNotNull(restored)
        assertEquals("Malta Trip", restored!!.name)
        assertEquals(setOf("p1", "p2"), restored.members)
        assertEquals("#7C3AED", restored.colorHex)
        assertFalse(restored.showOnMap)
        assertEquals("mine-folder-7c3aed", PlaceFolder.spriteId(restored.colorHex))
    }

    @Test
    fun legacyPlaceFolderWithoutColorOrVisibilityUsesDefaults() {
        val legacy = mapOf(
            "id" to "legacy-1",
            "name" to "Favorites",
            "members" to listOf("p1"),
        )
        val restored = PlaceFolder.fromMap(legacy)
        assertNotNull(restored)
        assertEquals("#0F9D58", restored!!.colorHex)
        assertTrue(restored.showOnMap)
    }

    @Test fun listAndPlaceIconRoundTripIndependently() {
        val folder = PlaceFolder("Favorites", icon = "COFFEE")
        val place = app.kite.core.Place("example", "Cafe", app.kite.core.LatLng(49.0, 17.0), "osm", savedIcon = "STAR")
        assertEquals("COFFEE", PlaceFolder.fromMap(folder.toMap())?.icon)
        assertEquals("STAR", PlaceCodec.decode(PlaceCodec.encode(place))?.savedIcon)
        assertEquals(null, PlaceFolder.fromMap(folder.toMap() - "icon")?.icon)
    }
}
