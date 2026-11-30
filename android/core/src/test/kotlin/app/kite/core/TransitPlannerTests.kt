package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransitPlannerTests {
    @Test fun connectionKeepsTransferFareRulesAndTicketLinks() {
        val page = Transitous.parsePage(
            """{
                "previousPageCursor":"EARLIER|1","nextPageCursor":"LATER|2",
                "itineraries":[{
                    "duration":600,
                    "legs":[
                        {"mode":"WALK"},
                        {"mode":"BUS","fareTransferIndex":0,"agencyName":"Regional bus",
                         "agencyFareUrl":"https://operator.example/fares","wheelchairAccessible":"ACCESSIBLE"},
                        {"mode":"TRAM","fareTransferIndex":0,"bikesAllowed":true,"reservation":"COMPULSORY",
                         "ticketUrls":{"web":"javascript:alert(1)"}}
                    ],
                    "fareTransfers":[{
                        "rule":"A_AB",
                        "effectiveFareLegProducts":[
                            [{"name":"Single","amount":27.5,"currency":"CZK","riderCategory":{"riderCategoryName":"Adult"}},
                             {"name":"Child","amount":15,"currency":"CZK"},
                             {"name":"Invalid","amount":1,"currency":"ZZZ"}],
                            [{"name":"Not Required","amount":4,"currency":"CZK"}]
                        ],
                        "transferProducts":[{"name":"Transfer","amount":3,"currency":"CZK"}]
                    }]
                }]
            }""".encodeToByteArray(),
        )
        val trip = page.trips.single()
        assertEquals("EARLIER|1", page.earlier)
        assertEquals("LATER|2", page.later)
        val fare = trip.fares.single()
        assertEquals(listOf(1, 2), fare.rideIndices)
        assertEquals(listOf(listOf("Single", "Child"), listOf("Transfer")), fare.ticketChoices.map { group -> group.map { it.name } })
        assertEquals(27.5, fare.ticketChoices.first().first().amount)
        assertEquals("Adult", fare.ticketChoices.first().first().riderCategory)
        assertEquals("https://operator.example/fares", trip.rides.first().operator?.fareInfoUrl)
        assertNull(trip.rides.last().operator?.ticketUrl)
        assertTrue(trip.rides.first().wheelchairAccessible)
        assertTrue(trip.rides.last().bikesAllowed && trip.rides.last().reservationRequired)
    }

    @Test fun nearbyBoardKeepsBoardingStopNamesAndNamedBoardKeepsItsOwnPlatforms() {
        val fixture = """{"stopTimes":[
            {"mode":"TRAM","routeShortName":"4","place":{"stopId":"a","name":"Hlavní nádraží","departure":"2026-11-27T15:10:00Z"}},
            {"mode":"BUS","routeShortName":"19","place":{"stopId":"b","name":"Fibichova","departure":"2026-11-27T15:13:00Z"}}
        ]}""".encodeToByteArray()
        assertEquals(listOf("Hlavní nádraží", "Fibichova"), Transitous.parseStopTimes(fixture).map { it.stopName })
        assertEquals("Hlavní nádraží", Transitous.parseStopTimes(fixture, exactStopId = "a").single().stopName)
    }

    @Test fun boardingWaitUsesTheLiveArrivalAndSubtractsTheWalkOnlyOnce() {
        val walk = TransitLeg(true, "WALK", depart = 0, arrive = 120_000, durationSeconds = 120.0)
        val bus = TransitLeg(false, "BUS", depart = 180_000, arrive = 600_000, tripId = "bus")
        val train = TransitLeg(false, "TRAIN", depart = 960_000, arrive = 1_560_000, tripId = "rail")
        val trip = TransitTrip(0, train.arrive, 1_560.0, 1, listOf(walk, bus, walk, train))
        val at = LatLng(49.6, 17.25)
        val liveBus = TransitLive(null, TransitCall("1", "Bus stop", at, 720_000, null), false, emptyList())
        val liveTrain = TransitLive(TransitCall("2", "Platform", at, null, 1_020_000), null, false, emptyList())
        val live = mapOf("bus" to liveBus, "rail" to liveTrain)

        assertEquals(BoardingWait(120_000, 180_000), trip.boardingWait(1, live))
        assertEquals(BoardingWait(840_000, 1_020_000), trip.boardingWait(3, live))
        assertNull(trip.boardingWait(2, live))
        assertNull(trip.boardingWait(3, live + ("rail" to liveTrain.copy(cancelled = true))))
        assertNull(trip.boardingWait(3, live + ("bus" to liveBus.copy(exit = liveBus.exit?.copy(arrival = 970_000)))))
    }
}
