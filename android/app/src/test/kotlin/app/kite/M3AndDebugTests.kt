package app.kite

import app.kite.ui.M3AccordionController
import app.kite.ui.SettingsScreen
import app.kite.ui.searchSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class M3AndDebugTests {
    @Test fun accordionControllerTogglesIndividualAndAllSections() {
        val ctrl = M3AccordionController(initialExpandAll = false)
        assertFalse(ctrl.register("grp:a", false))
        assertFalse(ctrl.register("grp:b", false))
        assertFalse(ctrl.anyExpanded)

        ctrl.toggle("grp:a", false)
        assertTrue(ctrl.isExpanded("grp:a", false))
        assertFalse(ctrl.isExpanded("grp:b", false))
        assertTrue(ctrl.anyExpanded)

        // With anyExpanded == true, toggleAll collapses everything
        ctrl.toggleAll()
        assertFalse(ctrl.isExpanded("grp:a", false))
        assertFalse(ctrl.isExpanded("grp:b", false))
        assertFalse(ctrl.anyExpanded)

        // With all collapsed, toggleAll expands everything
        ctrl.toggleAll()
        assertTrue(ctrl.isExpanded("grp:a", false))
        assertTrue(ctrl.isExpanded("grp:b", false))
        assertTrue(ctrl.anyExpanded)
    }

    @Test fun reenteringSettingsRestoresOnlyTheManuallyExpandedGroup() {
        val ctrl = M3AccordionController(initialExpandAll = true)
        val keys = listOf("map", "card", "layout")
        keys.forEach { ctrl.register(it, ctrl.expandAllTarget) }
        ctrl.toggleAll()
        ctrl.toggle("card", false)
        assertEquals(listOf(false, true, false), keys.map { ctrl.register(it, ctrl.expandAllTarget) })
    }

    @Test fun debugAndColorfulIconsAreDiscoverableInSettingsSearch() {
        assertTrue(searchSettings("barevné ikonky").any { it.screen == SettingsScreen.APPEARANCE })
        assertTrue(searchSettings("debug hud").any { it.screen == SettingsScreen.DIAGNOSTICS })
        assertTrue(searchSettings("záznamník").any { it.screen == SettingsScreen.DIAGNOSTICS })
    }

    @Test fun debugRecorderBoundsRingBufferAndFormatsEvents() {
        KiteDebugRecorder.clear()
        for (i in 1..450) {
            KiteDebugRecorder.record("TEST", "ev_$i", "detail_$i", durationMs = i.toLong())
        }
        assertEquals(400, KiteDebugRecorder.eventCount())
        val latest = KiteDebugRecorder.recentEvents(2)
        assertEquals("ev_449", latest[0].name)
        assertEquals("ev_450", latest[1].name)
        val line = KiteDebugRecorder.formatEvent(latest[1])
        assertTrue(line.contains("[TEST] ev_450 — detail_450 [450ms]"))
    }
}
