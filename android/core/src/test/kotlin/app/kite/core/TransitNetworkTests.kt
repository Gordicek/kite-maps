package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TransitNetworkTests {
    private fun fixture(): ByteArray = javaClass.getResourceAsStream("/transit/map-trips-olomouc.json")!!.readBytes()
    private val now = isoMillis("2026-12-14T15:29:30Z")!!

    @Test fun mapTripsBecomeDeduplicatedCompactHopsWithoutAFakeStraightLine() {
        val snapshot = assertNotNull(TransitNetwork.parseMapTrips(fixture(), 1e5, now, TransitProviderId.OBEHY_MOTIS, simplifyMeters = 0.0))
        // 9 segments: 5 shaped, 2 short straight trams kept, 2 straight buses of a kilometre collapse into one hop and are left out.
        assertEquals(9, snapshot.segmentCount)
        assertEquals(7, snapshot.hops.size)
        assertEquals(1, snapshot.dropped)
        assertTrue(snapshot.hops.none { it.straight && it.lengthMeters > TransitNetwork.MAX_STRAIGHT_ROAD_HOP_METERS })
        val bus = snapshot.hops.first { it.styleClass == "bus" && it.pointCount == 12 }
        assertEquals(3, bus.lineCount, "three lines share the hop")
        assertEquals(1, bus.level, "a corridor of three lines shows at city zoom")
        assertEquals(0, TransitNetwork.levelFor(TransitLeg.Vehicle.BUS, TransitNetwork.BUS_CORRIDOR_LINES), "a backbone bus corridor shows from far out")
        assertNull(bus.line, "a shared corridor carries no single line's shield")
        assertEquals("#0076A3", bus.colorHex, "the feed's colour is kept")
        val tram = snapshot.hops.first { it.styleClass == "tram" && it.pointCount == 8 }
        assertEquals(1, tram.level, "trams show at city zoom")
        assertEquals(0, snapshot.hops.first { it.styleClass == "rail" }.level, "main rail shows from far out")
        assertEquals(2, snapshot.hops.first { it.styleClass == "bus" && it.line == "AEx" }.level, "a single bus line appears only when zoomed in")
        assertEquals("1", tram.line)
        assertEquals(-1.0, TransitNetwork.laneFor("bus"))
        assertEquals(1.0, TransitNetwork.laneFor("rail"))
        assertTrue(snapshot.hops.zipWithNext().all { (a, b) -> TransitNetwork.tierFor(a.styleClass) <= TransitNetwork.tierFor(b.styleClass) }, "buses first, rail last")
        assertTrue(snapshot.hops.all { it.coords.size % 2 == 0 && it.pointCount >= 2 })
    }

    @Test fun vehiclesComeFromTheSameAnswerWithoutASecondRequest() {
        val snapshot = TransitNetwork.parseMapTrips(fixture(), 1e5, now, TransitProviderId.OBEHY_MOTIS, simplifyMeters = 0.0)!!
        assertEquals(4, snapshot.pieces.size, "one piece per trip about to leave; nothing glides along an undrawn straight hop")
        assertTrue(snapshot.pieces.none { it.line == "25" })
        val at = isoMillis("2026-12-14T15:31:30Z")!!
        val vehicles = TransitNetwork.vehicles(snapshot.pieces, at, TransitProviderId.OBEHY_MOTIS)
        val bus = vehicles.firstOrNull { it.line == "16" }
        assertNotNull(bus, "the bus is under way")
        assertEquals(1, bus.delay, "one minute late against the timetable")
        assertEquals("obehy-motis-rt", bus.source)
        assertTrue(bus.position!!.lat in 49.5..49.7 && bus.position!!.lng in 17.2..17.3)
        assertEquals("obehy-motis-tt", vehicles.first { it.line == "1" }.source, "a timetabled trip is marked as an estimate")
        assertEquals(4, vehicles.size, "the three buses sharing the hop are three vehicles")
        assertTrue(TransitNetwork.vehicles(snapshot.pieces, isoMillis("2026-12-14T15:40:00Z")!!).isEmpty(), "nothing runs after the pieces end")
    }

    @Test fun geojsonIsAFewMultiLineStringsPerColourAndClass() {
        val snapshot = TransitNetwork.parseMapTrips(fixture(), 1e5, now, TransitProviderId.OBEHY_MOTIS, simplifyMeters = 0.0)!!
        val json = TransitNetworkGeoJson.network(snapshot, dark = false)
        assertTrue(json.startsWith("{\"type\":\"FeatureCollection\",\"features\":["))
        val parsed = Json.parse(json) as Map<*, *>
        val features = parsed["features"] as List<*>
        assertTrue(features.size in 1..snapshot.hops.size)
        var previousTier = -1
        for (f in features) {
            val props = (f as Map<*, *>)["properties"] as Map<*, *>
            val geometry = f["geometry"] as Map<*, *>
            assertEquals("MultiLineString", geometry["type"])
            for (line in geometry["coordinates"] as List<*>) for (pt in line as List<*>) {
                val xy = pt as List<*>
                assertTrue((xy[0] as Double) in 14.0..19.0 && (xy[1] as Double) in 48.0..51.0, "longitude first, then latitude")
            }
            val tier = props["tier"].toString().toInt()
            assertTrue(tier >= previousTier)
            previousTier = tier
            assertTrue(setOf("rail", "metro", "tram", "bus", "trolley", "ferry", "other").contains(props["cls"]))
        }
        assertTrue(json.contains("\"cls\":\"bus\"") && json.contains("\"lvl\":0") && json.contains("\"colorNight\":"))
        val (shields, badges) = TransitNetworkGeoJson.shields(snapshot, dark = false, max = 48)
        assertTrue(shields.contains("\"shield\":\"kite-net-shield-"))
        val labels = (Json.parse(shields) as Map<*, *>)["features"] as List<*>
        assertEquals(badges.size, labels.size)
        for (feature in labels) {
            val props = (feature as Map<*, *>)["properties"] as Map<*, *>
            assertTrue(snapshot.hops.any { it.styleClass == props["cls"] }, "shield must obey the same mode filter as its line")
        }
        assertTrue(badges.isNotEmpty() && badges.all { it.label.isNotBlank() })
        assertTrue(badges.none { it.label == "16" }, "the shared bus corridor has no shield")
    }

    @Test fun simplificationKeepsTheEndsAndCutsVertices() {
        val snapshot = TransitNetwork.parseMapTrips(fixture(), 1e5, now, TransitProviderId.OBEHY_MOTIS, simplifyMeters = 0.0)!!
        val train = snapshot.hops.first { it.styleClass == "rail" && it.pointCount > 100 }
        val simplified = TransitNetwork.simplify(train.coords, 30.0)
        assertTrue(simplified.size < train.coords.size)
        assertEquals(train.coords[0], simplified[0])
        assertEquals(train.coords[1], simplified[1])
        assertEquals(train.coords[train.coords.size - 2], simplified[simplified.size - 2])
        assertEquals(train.coords[train.coords.size - 1], simplified[simplified.size - 1])
    }

    @Test fun geometrySignatureIgnoresDirectionAndIsoTimesMatchJavaTime() {
        val a = doubleArrayOf(49.5912, 17.2501, 49.5918, 17.2510, 49.5925, 17.2519)
        val b = doubleArrayOf(49.5925, 17.2519, 49.5918, 17.2510, 49.5912, 17.2501)
        assertEquals(TransitNetwork.geometryKey(a), TransitNetwork.geometryKey(b))
        assertTrue(TransitNetwork.geometryKey(a) != TransitNetwork.geometryKey(a.copyOf().also { it[2] += 0.0002 }))
        assertEquals(java.time.Instant.parse("2026-12-14T15:23:00Z").toEpochMilli(), isoMillis("2026-12-14T15:23:00Z"))
        assertEquals(java.time.Instant.parse("2026-03-01T00:00:00Z").toEpochMilli(), isoMillis("2026-03-01T00:00:00Z"))
        assertEquals(java.time.OffsetDateTime.parse("2026-12-14T16:23:00+01:00").toInstant().toEpochMilli(), isoMillis("2026-12-14T16:23:00+01:00"))
        assertNull(isoMillis("not a time"))
        assertEquals(0L, daysFromCivil(1970, 1, 1))
        assertEquals(daysFromCivil(2024, 2, 29) + 1, daysFromCivil(2024, 3, 1))
    }

    @Test fun malformedAnswersNeverThrow() {
        val empty = TransitNetwork.parseMapTrips("[]".toByteArray(), 1e5, now, TransitProviderId.TRANSITOUS)
        assertTrue(empty == null || empty.hops.isEmpty())
        assertNull(TransitNetwork.parseMapTrips("{}".toByteArray(), 1e5, now, TransitProviderId.TRANSITOUS))
        val cut = TransitNetwork.parseMapTrips("[{\"mode\":\"BUS\"".toByteArray(), 1e5, now, TransitProviderId.TRANSITOUS)
        assertTrue(cut == null || cut.hops.isEmpty())
        val odd = """[{"mode":"BUS","routeColor":"zz","polyline":"gcumH{ghhBkHcG","from":{"stopId":"a","name":"U \"Lípy\" \u00e9","modes":["BUS"],"lat":49.5,"lon":17.2},"to":{"stopId":"b","name":"Envelopa"},"trips":[{"tripId":"t1","displayName":"Bus \u2192 Nov\u00e1"}],"departure":"2026-12-14T15:20:00Z","arrival":"2026-12-14T15:22:00Z","distance":350,"realTime":false,"scheduledDeparture":"2026-12-14T15:20:00Z"},{"junk":[1,2,{"x":null}]},13,"str",null]""".toByteArray()
        val snapshot = TransitNetwork.parseMapTrips(odd, 1e5, now, TransitProviderId.TRANSITOUS, simplifyMeters = 0.0)
        val hop = assertNotNull(snapshot).hops.single()
        assertEquals("#2563EB", hop.colorHex, "an invalid feed colour falls back to the bus colour")
        assertEquals(2, hop.pointCount)
        assertTrue(hop.straight)
        assertEquals(1, snapshot.hops.size, "junk rows around the segment are skipped")
    }

    @Test fun sourceOrderPutsObehyFirstInCzechiaOnly() {
        val olomouc = Box(49.55, 17.20, 49.65, 17.30)
        val vienna = Box(48.18, 16.30, 48.26, 16.40)
        assertEquals(listOf(TransitProviderId.OBEHY_MOTIS, TransitProviderId.TRANSITOUS), TransitRouter.mapSourceOrder(CzechTransitSource.BOTH, olomouc))
        assertEquals(listOf(TransitProviderId.OBEHY_MOTIS, TransitProviderId.TRANSITOUS), TransitRouter.mapSourceOrder(CzechTransitSource.OBEHY, olomouc))
        assertEquals(listOf(TransitProviderId.TRANSITOUS), TransitRouter.mapSourceOrder(CzechTransitSource.TRANSITOUS, olomouc), "an explicit choice is respected")
        assertEquals(listOf(TransitProviderId.TRANSITOUS), TransitRouter.mapSourceOrder(CzechTransitSource.BOTH, vienna))
        // Planning keeps combining providers: Oběhy, then Transitous, then Google.
        assertEquals(listOf(TransitProviderId.OBEHY_MOTIS, TransitProviderId.TRANSITOUS, TransitProviderId.GOOGLE),
            TransitRouter.planChain(LatLng(49.59, 17.25), LatLng(49.20, 17.60), CzechTransitSource.BOTH, noGoogle = false))
    }

    @Test fun staticShapesMergeBehindTheLiveNetworkWithoutDuplicates() {
        val live = TransitNetwork.parseMapTrips(fixture(), 1e5, now, TransitProviderId.TRANSITOUS, simplifyMeters = 0.0)!!
        val extra = Transitous.Line(listOf(LatLng(48.2, 16.3), LatLng(48.21, 16.36), LatLng(48.3, 16.37)), 0xAA0000, false, listOf("4A"))
        val copies = live.hops.filterNot { it.straight }.take(2).map { Transitous.Line(it.points(), 0x123456, false, listOf("dup"), it.mode) }
        val filler = TransitNetwork.fromStaticLines(listOf(extra) + copies, TransitProviderId.TRANSITOUS, simplifyMeters = 0.0)!!
        val merged = TransitNetwork.merge(live, filler)
        assertEquals(live.hops.size + 1, merged.hops.size, "only the genuinely new street is added")
        assertEquals(1, merged.hops.count { it.line == "4A" })
        assertEquals("#AA0000", merged.hops.first { it.line == "4A" }.colorHex)
    }
}
