package app.kite

import app.kite.core.*
import org.junit.Test
import org.junit.Assert.*

class RoutingAndLayoutTest {
    private val stops = List(15) { i ->
        Place("id-$i", "Stop $i", LatLng(49.1, 17.1 + i * 0.001), "osm",
            transitModes = setOf(TransitLeg.Vehicle.BUS, TransitLeg.Vehicle.TRAM))
    }

    @Test fun allWaypointsAndModesSurviveJsonBackup() {
        val plan = SavedPlan("Extended route", stops, TravelMode.DRIVE, reminderAt = 1800000000000L)
        val restored = requireNotNull(SavedPlan.fromMap(requireNotNull(Json.parse(Json.write(plan.toMap())).asMap())))
        assertEquals(plan.id, restored.id)
        assertEquals(plan.reminderAt, restored.reminderAt)
        assertEquals(stops.map { it.id }, restored.points.map { it.id })
        assertEquals(stops.first().transitModes, restored.points.last().transitModes)
    }

    @Test fun damagedPlanDoesNotBecomeAShorterRoute() {
        val plan = SavedPlan("Test", stops, TravelMode.DRIVE)
        val points = stops.map(PlaceCodec::toMap).toMutableList()
        points[5] = points[5] - "lat"
        assertNull(SavedPlan.fromMap(plan.toMap() + ("points" to points)))
    }

    @Test fun jsonRetainsFolderMembersAndVisibility() {
        val folder = PlaceFolder("School", stops.map { it.id }.toSet(), showOnMap = false)
        val decoded = PlaceFolder.fromMap(requireNotNull(Json.parse(Json.write(folder.toMap())).asMap()))
        assertEquals(folder, decoded)
    }

    @Test fun laneFallbackRejectsUnmarkedOrConflictingLanes() {
        val turn = Lane(listOf("left"), false)
        val through = Lane(listOf("straight"), true)
        assertTrue(LaneGuide.through(listOf(turn, through)))
        assertFalse(LaneGuide.through(listOf(turn, Lane(emptyList(), true))))
        assertFalse(LaneGuide.through(listOf(turn, Lane(listOf("right"), true))))
        assertFalse(LaneGuide.through(listOf(through, through)))
    }

    @Test fun stripCentersInRemainingSpaceForBothSpeedCards() {
        for (height in listOf(68, 128)) {
            val speed = ControlSlot(0, 0, 68, height)
            val strip = requireNotNull(ControlSlot.roadStrip(350, 520, true, 72, 240, 54, 6, .5f, speed))
            assertEquals(strip.y - speed.bottom - 6, 520 - strip.bottom)
            assertFalse(strip.conflicts(speed, 6))
            val mirror = speed.copy(x = 282, y = 520 - height)
            val right = requireNotNull(ControlSlot.roadStrip(350, 520, false, 72, 240, 54, 6, .5f, mirror))
            assertEquals(right.y, mirror.y - right.bottom - 6)
        }
    }

    @Test fun compactControlStackUsesFreeSpaceWithoutMovingOtherButtons() {
        val occupied = mutableListOf(ControlSlot(0, 0, 72, 124), ControlSlot(0, 130, 72, 110))
        val desired = ControlSlot(280, 220, 48, 48)
        repeat(10) {
            val slot = desired.place(320, 250, 6, occupied)
            assertTrue(slot.x >= 0 && slot.y >= 0 && slot.right <= 320 && slot.bottom <= 250)
            assertTrue(occupied.none { it.conflicts(slot, 6) })
            occupied.add(slot)
        }
        val untouched = ControlSlot(90, 0, 48, 48)
        assertEquals(untouched, untouched.place(320, 250, 6, occupied.take(2)))
    }
}
