package app.kite

import app.kite.ui.RoadRefs
import app.kite.ui.stripDisplayedRoadRefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoadRefDedupTests {
    @Test
    fun `removes exact road refs and leaves surrounding street name`() {
        assertNull(stripDisplayedRoadRefs("D35", listOf("D35")))
        assertNull(stripDisplayedRoadRefs("D35 / E462", listOf("D35", "E462")))
        assertEquals("Brno", stripDisplayedRoadRefs("Brno, D35", listOf("D35")))
        assertEquals("Olomoucká", stripDisplayedRoadRefs("Olomoucká (I/35)", listOf("I/35")))
        assertEquals("Odbočte vpravo", stripDisplayedRoadRefs("Odbočte vpravo na I/35", listOf("I/35")))
    }

    @Test
    fun `detects Czech Class I II III and European motorway refs without US false positives`() {
        assertEquals(listOf("I/35", "D35"), RoadRefs.find("Odbočte na I/35 směr D35"))
        assertEquals(listOf("E462"), RoadRefs.find("Continue on E462"))
        // Should not turn plain house or platform numbers into I-15 / A-12
        assertEquals(emptyList<String>(), RoadRefs.find("Nástupiště A 12, dům I 15"))
        assertEquals(listOf("I-80"), RoadRefs.find("Take I-80 West"))
    }
}
