package app.kite.core

import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CzechRailTests {
    private val departure = Instant.parse("2026-11-27T23:03:00Z").toEpochMilli()
    private val train = TransitLeg(false, "REGIONAL_RAIL", line = "S1", fromName = "Branka u Opavy", toName = "Ostrava-Svinov",
        depart = departure, operator = TransitOperator("České dráhy, a.s.", null, null, null), trainName = "Os 3437")

    @Test fun ticketLinksUseLocalDateAtMidnightAndExactStationIds() {
        val cd = CzechRail.booking(train, czech = true)
        assertEquals("https://www.cd.cz/eshop/apiform?cmdSearch=true&date=28.11.2026&time=00:03&f=Branka%20u%20Opavy&t=Ostrava-Svinov&lang=cs", cd)
        assertEquals(CzechRail.TrainDay("3437", LocalDate.parse("2026-11-28")), CzechRail.lookup(train))
        val leo = train.copy(fromName = "Ostrava-Svinov", toName = "Olomouc hlavní nádraží",
            operator = TransitOperator("Leo Express s.r.o.", null, null, null),
            calls = listOf(
                TransitCall("cz-CZPTT_czptt:stop:CZ:34434:platform:2", "", LatLng(49.8, 18.2), null, departure),
                TransitCall("cz-CZPTT_czptt:stop:CZ:34362", "", LatLng(49.6, 17.3), departure, null),
            ))
        assertEquals("https://www.leoexpress.com/cs/vysledky-vyhledavani?currency=CZK&lang=cs&from=5434434&to=5434362&date=28.11.2026&returnDate=&fromName=Ostrava-Svinov&toName=Olomouc%20hlavn%C3%AD%20n%C3%A1dra%C5%BE%C3%AD",
            CzechRail.booking(leo, czech = true))
        assertNull(CzechRail.lookup(leo))
    }

    @Test fun parsesBothRailClosuresAndIncidentsAndDoesNotUseOutdatedRows() {
        val json = """{"Trains":[{"Vyluky":[
            {"Useky":["Trať 280: Lipník – Hranice"],"Href":"/jizdni-rad/omezeni-provozu/vyluka/18996","Od":"01.02.2026 00:05","Do":"12.12.2026 23:55"}
            ],"Mimo":[
            {"Useky":["Ostrava-Svinov – Bohumín"],"Href":"https://unknown.example/","Od":"25.11.2026 00:00","Do":"27.11.2026 05:00"}
        ]}]}"""
        val reports = CzechRail.parseRestrictions(json.encodeToByteArray()).orEmpty()
        assertEquals(2, reports.size)
        assertTrue(reports.first().appliesToTime(train))
        assertEquals("https://www.cd.cz/jizdni-rad/omezeni-provozu/vyluka/18996", reports.first().url)
        assertFalse(reports.last().appliesToTime(train))
        assertNull(reports.last().url)
    }

    @Test fun resolvesRailStationFromExactCodeWithoutChoosingAmbiguousIds() {
        val json = """[{"cities":[{"stations":[
            {"id":372825007,"available":true,"stationsTypes":["TRAIN_STATION"],"sr70Number":5434434},
            {"id":372825005,"available":true,"stationsTypes":["TRAIN_STATION"],"sr70Number":5434362},
            {"id":2,"available":true,"stationsTypes":["TRAIN_STATION"],"sr70Number":5434362},
            {"id":3,"available":true,"stationsTypes":["BUS_STATION"],"sr70Number":5434434}
        ]}]}]"""
        assertEquals(mapOf("5434434" to 372825007L), CzechRail.parseRegioStations(json.encodeToByteArray()))
    }
}
