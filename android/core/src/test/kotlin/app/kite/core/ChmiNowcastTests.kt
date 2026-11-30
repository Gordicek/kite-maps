package app.kite.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ChmiNowcastTests {
    @Test fun selectsLatestRunWithRemainingForecastAndReadsOnlyItsValidPngs() {
        val now = Instant.parse("2026-11-27T21:38:00Z").toEpochMilli()
        val index = """
            <a href="pacz2gmaps3.fct_z_cappi020.20261127.2030.ft60s10.tar">expired</a>
            <a href="pacz2gmaps3.fct_z_cappi020.20261127.2130.ft60s10.tar">newest</a>
            <a href="pacz2gmaps3.fct_z_cappi020.20261127.2140.ft60s10.tar">future</a>
            <a href="pacz2gmaps3.fct_z_cappi020.20261127.2125.ft60s10.tar">older publication</a>
        """
        val run = assertNotNull(ChmiNowcast.latestIn(index, now))
        assertEquals(Instant.parse("2026-11-27T21:30:00Z").toEpochMilli(), run.issuedAt)
        val png = ByteArray(24).apply { this[0] = 0x89.toByte(); "PNG".encodeToByteArray().copyInto(this, 1) }
        val tar = member("20261127.2130/pacz2gmaps3.fct_z_cappi020.20261127.2230.60.png", png) +
            member("20261127.2130/pacz2gmaps3.fct_z_cappi020.20261127.2140.10.png", png) +
            member("20261127.2130/pacz2gmaps3.fct_z_cappi020.20261127.2140.60.png", png) + ByteArray(1024)
        assertEquals(listOf(run.issuedAt + 600_000, run.issuedAt + 3_600_000),
            ChmiNowcast.readArchive(run, tar).map { it.validAt })
    }

    private fun member(name: String, bytes: ByteArray): ByteArray {
        val header = ByteArray(512)
        name.encodeToByteArray().copyInto(header)
        bytes.size.toString(8).padStart(11, '0').encodeToByteArray().copyInto(header, 124)
        header[156] = '0'.code.toByte()
        return header + bytes.copyOf(512)
    }
}
