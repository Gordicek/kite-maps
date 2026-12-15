package app.kite

import app.kite.ui.resolveStopListScrollIndex
import app.kite.ui.shouldDismissSheet
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

class MapSheetGestureTests {
    @Test fun mapCardStaysOpenForShortPullsAndDismissesWhenPulledBelowItsRestingPosition() {
        assertFalse(shouldDismissSheet(projectedHeight = 320f, lowestVisible = 330f))
        assertFalse(shouldDismissSheet(projectedHeight = 260f, lowestVisible = 330f))
        assertTrue(shouldDismissSheet(projectedHeight = 150f, lowestVisible = 330f))
        assertTrue(shouldDismissSheet(projectedHeight = 0f, lowestVisible = 330f))
    }

    @Test fun quickActionResultsAutoMinimizeToPeekOnMapMovement() {
        assertEquals(SheetDetent.PEEK, browseDetentAfterMapGesture(SheetDetent.HALF, hasSelected = false, hasResults = true))
        assertEquals(SheetDetent.PEEK, browseDetentAfterMapGesture(SheetDetent.FULL, hasSelected = false, hasResults = true))
        assertEquals(SheetDetent.PEEK, browseDetentAfterMapGesture(SheetDetent.PEEK, hasSelected = false, hasResults = true))
        assertEquals(SheetDetent.PEEK, browseDetentAfterMapGesture(SheetDetent.HALF, hasSelected = true, hasResults = true))
        assertEquals(SheetDetent.FULL, browseDetentAfterMapGesture(SheetDetent.FULL, hasSelected = true, hasResults = true))
        assertEquals(SheetDetent.HALF, browseDetentAfterMapGesture(SheetDetent.HALF, hasSelected = false, hasResults = false))
    }

    @Test fun alongRouteListScrollTargetResolvesCurrentlyViewedPlaceIndex() {
        val visibleIds = listOf("fuel-1", "fuel-2", "fuel-3", "fuel-4")
        assertEquals(2, resolveStopListScrollIndex(visibleIds, "fuel-3"))
        assertEquals(0, resolveStopListScrollIndex(visibleIds, "fuel-1"))
        assertEquals(-1, resolveStopListScrollIndex(visibleIds, "missing"))
        assertEquals(-1, resolveStopListScrollIndex(visibleIds, null))
    }
}
