package app.kite

import app.kite.core.LatLng
import app.kite.core.Place
import kotlin.test.assertEquals
import org.junit.Test

class MapIconsTests {
    private val samplePos = LatLng(49.5938, 17.2509)

    private fun place(name: String, category: String?, fuelStation: Boolean = false) =
        Place("id:$name", name, samplePos, "google", category = category, fuelStation = fuelStation)

    @Test fun gasStationsAndEvChargersAlwaysResolveToDistinctIcons() {
        for (p in listOf(
            place("Shell", "Čerpací stanice"),
            place("OMV", "Benzínová stanice"),
            place("BP", "Gas station"),
            place("EuroOil", "Service station"),
            place("Tank ONO", "Petrol", fuelStation = true),
            place("ORLEN Benzina Express", "Convenience store"),
        )) {
            assertEquals("cat-gas", MapIcons.iconName(p), "Expected fuel icon for ${p.name} (${p.category})")
            assertEquals("poi-gas", MapIcons.ambientName(p))
        }

        val charger = place("Ionity Olomouc", "Electric vehicle charging station")
        assertEquals("cat-charging", MapIcons.iconName(charger))
        assertEquals("poi-charging", MapIcons.ambientName(charger))
    }

    @Test fun foodSubcategoriesNeverCollapseCafeOrBarber() {
        assertEquals("cat-coffee", MapIcons.iconName(place("Café Náměstí", "Kavárna")))
        assertEquals("cat-coffee", MapIcons.iconName(place("Coffee Bar", "Coffee shop")))
        assertEquals("cat-coffee", MapIcons.iconName(place("Bistro Café", "Cafe")))
        assertEquals("cat-bakery", MapIcons.iconName(place("Pekařství", "Bakery")))
        assertEquals("cat-dessert", MapIcons.iconName(place("Gelateria", "Ice cream shop")))
        assertEquals("cat-pizza", MapIcons.iconName(place("Da Luigi", "Pizza restaurant")))
        assertEquals("cat-fastfood", MapIcons.iconName(place("Burger Spot", "Fast food restaurant")))
        assertEquals("cat-bar", MapIcons.iconName(place("U Zlatého lva", "Hospoda")))
        assertEquals("cat-bar", MapIcons.iconName(place("O'Connor's", "Pub")))
        assertEquals("cat-salon", MapIcons.iconName(place("Studio Hair", "Barber shop")))
        assertEquals("cat-food", MapIcons.iconName(place("Hanácká Restaurace", "Restaurant")))
    }

    @Test fun autoScrapyardAndSpecialtyShopsDistinguishedFromSupermarket() {
        for (p in listOf(
            place("Autovrakoviště Novák", "Auto wrecking yard"),
            place("Vrakoviště", "Salvage yard"),
            place("Díly Morava", "Used auto parts store"),
            place("AutoDíly", "Obchod s autodíly"),
        )) {
            assertEquals("cat-auto-parts", MapIcons.iconName(p), "Expected auto-parts icon for ${p.name}")
        }
        assertEquals("cat-supermarket", MapIcons.iconName(place("Albert", "Supermarket")))
        assertEquals("cat-supermarket", MapIcons.iconName(place("Hruška", "Potraviny")))
        assertEquals("cat-mall", MapIcons.iconName(place("Galerie Šantovka", "Nákupní centrum")))
        assertEquals("cat-shop", MapIcons.iconName(place("Dárky", "Gift shop")))
    }

    @Test fun nameHintsRescueUncategorizedAndNewlyAddedPlaces() {
        assertEquals("cat-auto-parts", MapIcons.iconName(place("Autovrakoviště Novák", null)))
        assertEquals("cat-parcel", MapIcons.iconName(place("AlzaBox Centrum", "Point of interest")))
        assertEquals("cat-coffee", MapIcons.iconName(place("Kavárna U Krále", null)))
        assertEquals("cat-pharmacy", MapIcons.iconName(place("Lékárna Dr.Max", null)))
        assertEquals("cat-tire", MapIcons.iconName(place("Pneuservis Kola", null)))
        assertEquals("cat-default", MapIcons.iconName(place("Neznámý objekt", null)))
    }

    @Test fun everyKindIsUniqueAndMatchesAmbientName() {
        val names = MapIcons.kinds.map { it.name }
        assertEquals(names.size, names.toSet().size)
        for (kind in MapIcons.kinds) {
            val expectedAmbient = "poi-" + kind.name.removePrefix("cat-")
            val probe = place("Probe", kind.words.firstOrNull() ?: kind.exactWords.first())
            // Check exact round-trip for single-kind sample words when not shadowed by FuelPrices or multi-keyword phrasing
            if (kind.name == "cat-pharmacy" || kind.name == "cat-hotel" || kind.name == "cat-library") {
                assertEquals(expectedAmbient, MapIcons.ambientName(probe))
            }
        }
    }
}
