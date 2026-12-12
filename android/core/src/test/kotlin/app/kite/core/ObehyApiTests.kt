package app.kite.core

import java.time.Instant
import kotlin.test.*

class ObehyApiTests {
    @Test fun canonicalCellsClampSplitAndKeepExactEdges() {
        val whole = ObehyVehicleGrid.cellsFor(Box(-10.0, -10.0, 100.0, 100.0))
        assertEquals(36, whole.size)
        assertEquals("11,48,12,49", whole.first().key)
        assertEquals("19,51,20,52", whole.last().key)
        assertEquals(emptyList(), ObehyVehicleGrid.cellsFor(Box(49.0, Double.NaN, 50.0, 15.0)))
        val cell = Box(49.5, 17.25, 49.75, 17.5)
        assertEquals(listOf("17.25,49.5,17.5,49.75"), ObehyVehicleGrid.cellsFor(cell) { true }.map { it.key })
    }

    @Test fun positionTimestampTakesPrecedenceAndNewerFixWins() {
        val base = mapOf("vehicle_id" to "v", "latitude" to 49.5, "longitude" to 17.25)
        val older = requireNotNull(ObehyApi.parseVehicle(base + mapOf(
            "position_at" to "2026-12-08T06:00:00Z", "last_seen" to "2026-12-08T06:02:00Z")))
        val newer = requireNotNull(ObehyApi.parseVehicle(base + mapOf(
            "longitude" to 17.3, "last_seen" to "2026-12-08T06:01:00Z")))
        assertEquals(listOf(newer), ObehyVehicleGrid.mergeVehicles(listOf(older, newer, older)))
        assertNull(ObehyApi.coordinates(base + ("latitude" to 95.0)))
        // A hostile stamp sorts oldest, never drops the row and never crashes the parse.
        assertEquals(0L, ObehyApi.parseVehicle(base + ("last_seen" to "not a timestamp"))?.reportedAt)
    }

    @Test fun railIdIsEncodedAsOneOriginalPathSegment() {
        // One decode at the HTTP server must recover the original key, including literal %3A.
        assertEquals("czptt%3Atrip%3APa%253A0054", ObehyApi.segment("czptt:trip:Pa%3A0054"))
        assertEquals("A%2FB%20C", ObehyApi.segment("A/B C")) // a slash would split the path
        assertEquals("50%25", ObehyApi.segment("50%"))
        assertEquals("%25zz", ObehyApi.segment("%zz")) // an invalid escape is escaped itself
        assertFails { ObehyApi.segment(".") }
        assertFails { ObehyApi.segment("..") }
    }

    @Test fun trolleybusFilterUsesMotisBusButKeepsOnlyVerifiedTrolleybuses() {
        val options = TransitOptions(modes = setOf(TransitModeFilter.TROLLEYBUS))
        assertEquals("&transitModes=BUS", options.query())
        val transport = Json.write(mapOf("itineraries" to listOf(
            mapOf("legs" to listOf(mapOf("mode" to "BUS", "routeType" to 800, "routeShortName" to "102"))),
            mapOf("legs" to listOf(mapOf("mode" to "BUS", "routeType" to 704, "routeShortName" to "50"))),
        )))
        val trips = Transitous.parse(transport.encodeToByteArray())
        assertEquals(listOf(TransitLeg.Vehicle.TROLLEYBUS, TransitLeg.Vehicle.BUS), trips.map { it.rides.single().vehicle })
        assertEquals(listOf("102"), trips.filter(options::accepts).map { it.rides.single().line })
    }

    @Test fun boardWithoutRealtimeDoesNotInventAZeroDelay() {
        val row = mapOf("trip_id" to "ride", "scheduled" to "2026-12-08T10:00:00+01:00",
            "line" to mapOf("short_name" to "4", "mode" to "tram"), "alert_ids" to listOf("alert"))
        val scheduled = requireNotNull(ObehyApi.departure(row, "U Bystřičky"))
        assertEquals(TransitRealtimeKind.SCHEDULED, scheduled.realtimeKind)
        assertNull(scheduled.delayMinutes)
        assertEquals(listOf("alert"), scheduled.alertIds)
        val stale = requireNotNull(ObehyApi.departure(row + mapOf("estimated" to "2026-12-08T10:05:00+01:00", "stale" to true), null))
        assertEquals(scheduled.time, stale.time)
        assertTrue(stale.stale)
    }

    @Test fun enrichmentCannotAttachAnotherTripOrAmbiguousCallsOnALoop() {
        val at = LatLng(49.5, 17.2)
        val ride = TransitLeg(false, "TRAM", calls = listOf(
            TransitCall("a", "A", at, null, null), TransitCall("a", "A", at, null, null)), tripId = "motis")
        val trip = TransitTrip(null, null, 0.0, 0, listOf(ride))
        val request = ObehyApi.enrichRequests(listOf(trip))
        val metadata = mapOf("motis_trip_id" to "motis", "outcome" to "resolved",
            "trip" to mapOf("trip_id" to "native", "service_date" to "2026-12-08"),
            "calls" to listOf(mapOf("sequence" to 8, "location_id" to "a", "platform" to "1"),
                mapOf("sequence" to 14, "location_id" to "a", "platform" to "2")))
        assertEquals(trip, ObehyApi.applyEnrichment(trip, request, listOf(metadata + ("outcome" to "ambiguous"))))
        assertEquals(trip, ObehyApi.applyEnrichment(trip, request, listOf(metadata + ("motis_trip_id" to "other"))))
        val unresolvedCalls = ObehyApi.applyEnrichment(trip, request, listOf(metadata)).rides.single()
        assertEquals("native", unresolvedCalls.obehyTripId)
        assertEquals(ride.calls, unresolvedCalls.calls)
        val mapped = ObehyApi.applyEnrichment(trip, request, listOf(metadata + ("leg_calls" to true))).rides.single()
        assertEquals(listOf(8, 14), mapped.calls.map { it.sequence })
        assertEquals(listOf("1", "2"), mapped.calls.map { it.platform })
        assertFalse(mapped.stale)
    }

    @Test fun enrichmentStaysOffWhenTheLegsNamedStopsDoNotCheckOut() {
        val leg = ObehyApi.EnrichLeg("t1", "s1", "s3", listOf("s1", "s2", "s3"))
        fun row(calls: List<String>) = mapOf<String, Any?>("outcome" to "resolved", "motis_trip_id" to "t1",
            "calls" to calls.map { mapOf<String, Any?>("sequence" to 1, "location_id" to it) })
        assertTrue(ObehyApi.legStopsResolved(leg, row(listOf("s1", "s2", "s3"))))
        assertFalse(ObehyApi.legStopsResolved(leg, row(listOf("s1", "s2")))) // the named exit never showed up
        assertFalse(ObehyApi.legStopsResolved(leg, row(listOf("s3", "s2", "s1")))) // the leg runs backwards
        assertFalse(ObehyApi.legStopsResolved(leg, emptyMap())) // no calls at all: nothing resolved
    }

    @Test fun retryAfterReadsSecondsAndDates() {
        fun headers(value: String) = okhttp3.Headers.Builder().add("Retry-After", value).build()
        assertEquals(12L, ObehyApi.retryAfterSeconds(headers("12"), 0))
        assertEquals(0L, ObehyApi.retryAfterSeconds(headers("0"), 0))
        assertEquals(0L, ObehyApi.retryAfterSeconds(headers("-5"), 0))
        assertNull(ObehyApi.retryAfterSeconds(headers("soon"), 0))
        assertNull(ObehyApi.retryAfterSeconds(okhttp3.Headers.Builder().build(), 0))
        val now = Instant.parse("2026-11-11T11:58:00Z").toEpochMilli()
        assertEquals(120L, ObehyApi.retryAfterSeconds(headers("Wed, 11 Nov 2026 12:00:00 GMT"), now))
    }

    @Test fun isoStampsParseAndJunkDoesNot() {
        assertEquals(0L, obehyMoment("1970-01-01T00:00:00Z"))
        assertEquals(0L, obehyMoment("1970-01-01T02:00:00+02:00"))
        assertTrue(obehyMoment("2026-12-08T00:00:10Z")!! > 0)
        assertNull(obehyMoment("nope"))
        assertNull(obehyMoment(""))
        assertNull(obehyMoment(42))
    }
}

class ObehyGridCheckpointTests {
    private fun bounds(w: Double, s: Double, e: Double, n: Double) = ObehyBounds(w, s, e, n)

    @Test fun quarterDegreesPrintExactly() {
        assertEquals("14", obehyQuarter(56))
        assertEquals("14.25", obehyQuarter(57))
        assertEquals("14.5", obehyQuarter(58))
        assertEquals("14.75", obehyQuarter(59))
        assertEquals("0", obehyQuarter(0))
        assertEquals("-0.5", obehyQuarter(-2))
        assertEquals("-1", obehyQuarter(-4))
        assertEquals("-1.5", obehyQuarter(-6))
    }

    @Test fun cellKeysAreBboxStrings() {
        assertEquals("14,49,15,50", obehyCell(56, 196, 4).key)
        assertEquals("14.25,49.25,14.5,49.5", obehyCell(57, 197, 1).key)
    }

    @Test fun quartersSplitDownToAQuarterDegree() {
        val parts = obehyCell(56, 196, 4).quarters()
        assertEquals(listOf("14,49,14.5,49.5", "14.5,49,15,49.5", "14,49.5,14.5,50", "14.5,49.5,15,50"),
            parts.map { it.key })
        assertTrue(parts.all { it.size == 2 })
        assertEquals(emptyList(), parts[0].quarters()[0].quarters())
    }

    @Test fun emptyAndHostileViewportsAskNothing() {
        assertEquals(emptyList(), obehyCells(null))
        assertEquals(emptyList(), obehyCells(bounds(0.0, 0.0, 5.0, 5.0)))
        assertEquals(emptyList(), obehyCells(bounds(Double.NaN, 49.0, 15.0, 50.0)))
        assertEquals(emptyList(), obehyCells(bounds(14.0, 50.0, 15.0, 49.0)))
        assertEquals(emptyList(), obehyCells(bounds(15.0, 49.0, 14.0, 50.0)))
    }

    @Test fun viewportsClampToCzechia() {
        val whole = obehyCells(bounds(-10.0, -10.0, 100.0, 100.0))
        assertEquals(36, whole.size)
        assertEquals(obehyCells(OBEHY_AREA), whole)
    }

    @Test fun aSplitCellIsReplacedByItsOverlappingQuarters() {
        val cells = obehyCells(bounds(14.1, 49.2, 14.9, 49.8)) { it == "14,49,15,50" }
        assertEquals(listOf("14,49,14.5,49.5", "14.5,49,15,49.5", "14,49.5,14.5,50", "14.5,49.5,15,50"),
            cells.map { it.key })
        // Splitting everything leaves quarter-degree cells, still only overlapping ones.
        val all = obehyCells(bounds(14.1, 49.2, 14.9, 49.8)) { true }
        assertEquals(16, all.size)
        assertTrue(all.all { it.size == 1 })
    }

    @Test fun splitEdgesStayStrictSoCellsPrintExactly() {
        assertEquals(listOf("14,49,14.25,49.25"),
            obehyCells(bounds(14.0, 49.0, 14.25, 49.25)) { true }.map { it.key })
    }

    @Test fun theCheckpointSplitsFullCellsOnly() {
        val grid = ObehyVehicleGridCheckpoint()
        assertEquals(emptySet(), grid.fullCells)
        assertEquals(listOf("14,49,15,50"), grid.cells(bounds(14.0, 49.0, 15.0, 50.0)).map { it.key })
        grid.record("14,49,15,50", OBEHY_VEHICLES_LIMIT)
        assertEquals(setOf("14,49,15,50"), grid.fullCells)
        assertEquals(listOf("14,49,14.5,49.5", "14.5,49,15,49.5", "14,49.5,14.5,50", "14.5,49.5,15,50"),
            grid.cells(bounds(14.0, 49.0, 15.0, 50.0)).map { it.key })
        grid.record("14,49,15,50", 0)
        assertEquals(emptySet(), grid.fullCells)
    }
}

class ObehyVehicleMergeTests {
    private fun vehicle(
        id: String, lat: Double? = 50.0, lng: Double? = 14.0, positionAt: String? = null,
        lastSeen: String = "2026-12-08T00:00:00Z", bearing: Double? = 90.0, tripId: String? = "trip-1",
    ) = ObehyVehicleData(vehicle_id = id, latitude = lat, longitude = lng, position_at = positionAt,
        last_seen = lastSeen, bearing = bearing, trip_id = tripId)

    @Test fun unplacedVehiclesNeverDraw() {
        assertEquals(0, mergeObehyVehicles(listOf(listOf(vehicle("a", lat = null)))).size)
        assertEquals(0, mergeObehyVehicles(listOf(listOf(vehicle("a", lng = null)))).size)
        assertEquals(0, mergeObehyVehicles(listOf(listOf(vehicle("a", lat = 95.0)))).size)
        assertEquals(0, mergeObehyVehicles(listOf(listOf(vehicle(id = "  ")))).size) // a blank identity is no identity
        assertEquals(1, mergeObehyVehicles(listOf(listOf(vehicle("a")))).size)
    }

    @Test fun theNewestFixWinsAcrossCells() {
        val older = vehicle("a", lat = 50.1, positionAt = "2026-12-08T00:00:10Z")
        val newer = vehicle("a", lat = 50.2, positionAt = "2026-12-08T00:00:20Z")
        val merged = mergeObehyVehicles(listOf(listOf(older), listOf(newer)))
        assertEquals(1, merged.size)
        assertEquals(50.2, merged[0].latitude)
    }

    @Test fun aReportWithoutItsTimeFallsBackToLastSeen() {
        val seen = vehicle("a", lat = 50.1, lastSeen = "2026-12-08T00:00:30Z")
        val fixed = vehicle("a", lat = 50.2, positionAt = "2026-12-08T00:00:10Z")
        assertEquals(50.1, mergeObehyVehicles(listOf(listOf(fixed), listOf(seen)))[0].latitude)
    }

    @Test fun anUnparsableStampSortsOldest() {
        val broken = vehicle("a", lat = 50.1, positionAt = "yesterday", lastSeen = "nope")
        val good = vehicle("a", lat = 50.2, positionAt = "2026-12-08T00:00:10Z")
        assertEquals(50.2, mergeObehyVehicles(listOf(listOf(broken), listOf(good)))[0].latitude)
    }

    @Test fun aVehicleHeldAtANewerFixKeepsItsPosition() {
        val drawn = vehicle("a", lat = 50.5, lng = 14.5, positionAt = "2026-12-08T00:00:30Z", bearing = 270.0)
        val staleAnswer = vehicle("a", lat = 50.1, lng = 14.1, positionAt = "2026-12-08T00:00:20Z", bearing = 90.0,
            tripId = "trip-2")
        val merged = mergeObehyVehicles(listOf(listOf(staleAnswer)), held = listOf(drawn))
        assertEquals(1, merged.size)
        assertEquals(50.5, merged[0].latitude)
        assertEquals(14.5, merged[0].longitude)
        assertEquals(270.0, merged[0].bearing)
        assertEquals("2026-12-08T00:00:30Z", merged[0].position_at)
        assertEquals("trip-2", merged[0].trip_id) // the rest of the row stays the answer's own
    }

    @Test fun anOlderHeldFixLosesToTheAnswer() {
        val drawn = vehicle("a", lat = 50.5, positionAt = "2026-12-08T00:00:05Z")
        val freshAnswer = vehicle("a", lat = 50.2, positionAt = "2026-12-08T00:00:20Z")
        assertEquals(50.2, mergeObehyVehicles(listOf(listOf(freshAnswer)), held = listOf(drawn))[0].latitude)
    }

    @Test fun rowAmongKeepsTheNewestFixOfTheClickedVehicle() {
        val a1 = vehicle("a", positionAt = "2026-12-08T00:00:10Z")
        val a2 = vehicle("a", positionAt = "2026-12-08T00:00:40Z")
        val b = vehicle("b", positionAt = "2026-12-08T00:00:30Z")
        assertEquals(a2, obehyRowAmong(listOf(listOf(a1, b), listOf(a2)), "a"))
        assertNull(obehyRowAmong(listOf(listOf(a1, b)), "missing"))
    }

    @Test fun theGridMergeKeepsOneRoundForTheNext() {
        val grid = ObehyVehicleGridCheckpoint()
        val merged = grid.merge(listOf(listOf(vehicle("a"))))
        assertEquals(listOf("a"), merged.map { it.vehicle_id })
        assertEquals(merged, grid.held)
    }
}

class ObehyParseTests {
    @Test fun vehiclesParseRowsAndTheMapDrawsOnlyPlacedOnes() {
        val data = """
            {"release_id":"r1","generated_at":"2026-12-08T00:00:00Z","vehicles":[
              {"vehicle_id":"v1","feed":"cz-jdf","latitude":50.1,"longitude":14.2,"position_at":null,
               "last_seen":"2026-12-08T00:00:05Z","traits":{"low_floor":true},"sources":["jdf"],"extra":{"x":1}},
              {"latitude":50.2,"longitude":14.3},
              {"vehicle_id":"v2","latitude":"50.2","longitude":14.3},
              {"vehicle_id":"v3","latitude":95.0,"longitude":14.3},
              {"vehicle_id":"v4","latitude":50.4,"longitude":14.4,"line":{"route_id":"L1","mode":"BUS"}}
            ]}
        """.trimIndent()
        val answer = readVehicles(data.toByteArray()) ?: fail("no answer")
        // The parse keeps every row the shape allows; the map's placement check drops the rest.
        assertEquals(listOf("v1", "v2", "v3", "v4"), answer.vehicles.map { it.vehicle_id })
        assertEquals(true, answer.vehicles[0].traits?.low_floor)
        assertEquals("L1", answer.vehicles[3].line?.route_id)
        assertEquals(listOf("v1", "v4"), answer.vehicles.filter { obehyPlacedAt(it) != null }.map { it.vehicle_id })
        assertNull(readVehicles("not json".toByteArray()))
    }

    @Test fun aVehicleAnswerHostileRowsDropOut() {
        val data = """{"vehicles":["junk",42,null,{"vehicle_id":"v1"}]}"""
        assertEquals(listOf("v1"), readVehicles(data.toByteArray())?.vehicles?.map { it.vehicle_id })
    }

    @Test fun alertsKeepTheirObjectsAndDropJunkRows() {
        val data = """
            {"release_id":"r1","generated_at":"2026-12-08T00:00:00Z","at":"2026-12-08T00:00:00Z","alerts":[
              {"alert_id":"a1","source":"czptt","cause":"CONSTRUCTION","severity":"MINOR",
               "header":{"cs":"Výluka","en":"Closure"},"periods":[{"start":"2026-12-08T00:00:00Z"},"junk"],
               "informs":[{"kind":"route","id":"L1"},"junk"]},
              "junk"
            ]}
        """.trimIndent()
        val answer = readAlerts(data.toByteArray()) ?: fail("no answer")
        assertEquals(1, answer.alerts.size)
        val alert = answer.alerts[0]
        assertEquals("a1", alert.alert_id)
        assertEquals("Výluka", alert.header?.get("cs") as? String)
        assertEquals(1, alert.periods.size)
        assertEquals("2026-12-08T00:00:00Z", alert.periods[0].start)
        assertEquals(listOf("L1"), alert.informs.map { it.id })
    }

    @Test fun aDepartureBoardKeepsItsCursorAndAlertIds() {
        val data = """
            {"release_id":"r1","generated_at":"2026-12-08T00:00:00Z",
             "stop":{"location_id":"s1","name":"Tržnice","kind":"platform","modes":["TRAM"]},
             "since":"2026-12-08T00:00:00Z","until":"2026-12-08T01:00:00Z",
             "departures":[{"trip_id":"t1","location_id":"s1","sequence":3,"scheduled":"2026-12-08T00:05:00Z",
                            "line":{"route_id":"L8","short_name":"8","mode":"TRAM"},
                            "vehicle":{"vehicle_id":"v1","state":"moving","last_seen":"2026-12-08T00:00:00Z"},
                            "alert_ids":["a1"]},"junk"],
             "next":"cur sor","alerts":[],"stop_alerts":["a2"]}
        """.trimIndent()
        val board = readDepartures(data.toByteArray()) ?: fail("no board")
        assertEquals("Tržnice", board.stop?.name)
        assertEquals(1, board.departures.size)
        assertEquals("cur sor", board.next)
        assertEquals(listOf("a2"), board.stop_alerts)
        assertEquals("v1", board.departures[0].vehicle?.vehicle_id)
    }

    @Test fun compositionReadsItsPendingFields() {
        val data = """
            {"release_id":"r1","generated_at":"2026-12-08T00:00:00Z","trip_id":"t1","service_date":"2026-12-08",
             "status":"pending","retry_after_s":7,"sources":[{"lookup":"t1","source":"cd","outcome":null}],
             "units":[{"source":"cd","sequence":1,"kind":"locomotive","role":"lead","classes":[2],
                       "from_call":{"sequence":1,"location_id":"s1"},"open":false,"details":{}}],
             "segments":[{"from_call":{"sequence":1,"location_id":"s1"},"to_call":{"sequence":2,"location_id":"s2"},
                          "vehicles":[{"unit":1,"cab":{"front":true,"rear":false},"partial":false}]}],
             "stretches":[{"from_call":{"sequence":1,"location_id":"s1"},"to_call":{"sequence":2,"location_id":"s2"},
                           "segments":[0]}]}
        """.trimIndent()
        val composition = readComposition(data.toByteArray()) ?: fail("no composition")
        assertEquals("pending", composition.status)
        assertEquals(7, composition.retry_after_s)
        assertEquals(1, composition.units.size)
        assertEquals(listOf(2), composition.units[0].classes)
        assertEquals("s1", composition.units[0].from_call?.location_id)
        assertEquals(true, composition.segments[0].vehicles[0].cab?.front)
        assertEquals(listOf(0), composition.stretches[0].segments)
        // A 202 pending answer surfaces the server's retry hint in the adapter's wrapper.
        val answer = ObehyCompositionAnswer(composition, pending = true, retryAfterS = 7L)
        assertTrue(answer.pending)
        assertFalse(answer.ready)
    }

    @Test fun aTripReadsCallsRunAndLinks() {
        val data = """
            {"release_id":"r1","generated_at":"2026-12-08T00:00:00Z","trip_id":"t1","service_date":"2026-12-08",
             "journey":{"namespace":"czptt","key":"t1"},"line":{"route_id":"EX1","short_name":"EX","mode":"LONG_DISTANCE"},
             "realtime":{"lifecycle":"SCHEDULED","punctuality":"on_time","off_route":false,"stale":false,
                         "updated_at":"2026-12-08T00:00:00Z","sources":[]},
             "calls":[{"sequence":1,"location_id":"s1","name":"Praha","boarding":"normal","alighting":"normal","passed":true},
                      {"sequence":2,"location_id":"s2","name":"Pardubice","boarding":"normal","alighting":"normal","passed":false}],
             "next_call":2,"composition":true,
             "run":{"calls":[{"trip_id":"t2","call":{"sequence":1,"location_id":"s2","name":"Pardubice"}}],"next":1,"alerts":[]},
             "links":[{"kind":"continues","journey":{"namespace":"jdf","key":"k"}}],"shape":null}
        """.trimIndent()
        val trip = readTrip(data.toByteArray()) ?: fail("no trip")
        assertEquals("t1", trip.journey?.key)
        assertEquals("EX", trip.line?.short_name)
        assertEquals(2, trip.calls.size)
        assertEquals(2, trip.next_call)
        assertEquals(true, trip.composition)
        assertEquals("t2", trip.run?.calls?.get(0)?.trip_id)
        assertEquals("k", trip.links[0].journey?.key)
    }

    @Test fun enrichmentValidationKeepsOnlyResolvedLegs() {
        val call = { id: String -> ObehyTripCall(sequence = 0, location_id = id) }
        val request = ObehyEnrichLegRequest("t1", from_stop_id = "s1", to_stop_id = "s3", stop_ids = listOf("s2"))
        val good = ObehyEnrichedLeg(outcome = "resolved", trip = ObehyTripRef("t1", "2026-12-08"),
            calls = listOf(call("s1"), call("s2"), call("s3")))
        assertTrue(obehyResolvedLeg(request, good))

        fun rejects(leg: ObehyEnrichedLeg) = assertFalse(obehyResolvedLeg(request, leg), leg.outcome ?: "leg")
        rejects(good.copy(outcome = "pending"))
        rejects(good.copy(outcome = "unresolved"))
        rejects(good.copy(trip = null, journey = null))
        rejects(good.copy(calls = listOf(call("s1"), call("s2")))) // the named exit never showed up
        rejects(good.copy(calls = listOf(call("s3"), call("s2"), call("s1")))) // the leg runs backwards
        rejects(good.copy(calls = emptyList())) // nothing resolved at all
    }

    @Test fun enrichmentWithFewerLegsThanAskedResolvesOnlyThePairs() {
        val request = ObehyEnrichLegRequest("t1", from_stop_id = "s1", to_stop_id = "s1")
        val good = ObehyEnrichedLeg(outcome = "resolved", journey = ObehyJourneyKey("jdf", "k"),
            calls = listOf(ObehyTripCall(sequence = 0, location_id = "s1")))
        val legPairs = listOf(request, ObehyEnrichLegRequest("t2"))
            .zip(listOf(good)) { req, leg -> if (obehyResolvedLeg(req, leg)) ObehyResolvedLeg(req, leg) else null }
            .filterNotNull()
        assertEquals(1, legPairs.size)
        assertEquals("t1", legPairs[0].request.trip_id)
    }
}
