package app.kite.core

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** CZRAD COTREC forecast in transparent, georeferenced PNGs. */
object ChmiNowcast {
    private const val directory = "https://opendata.chmi.cz/meteorology/weather/radar/composite/fct_pseudocappi2km/png/"
    const val attribution = "ČHMÚ · CC BY 4.0"
    // Whole image bounds, including the transparent edge. The PNG is projected in EPSG:3857.
    val corners = listOf(LatLng(52.167, 11.267), LatLng(52.167, 20.770),
        LatLng(48.047, 20.770), LatLng(48.047, 11.267))

    private val archive = Regex("""pacz2gmaps3\.fct_z_cappi020\.(\d{8}\.\d{4})\.ft60s10\.tar""")
    private val image = Regex("""pacz2gmaps3\.fct_z_cappi020\.(\d{8}\.\d{4})\.(10|20|30|40|50|60)\.png""")
    private val format = DateTimeFormatter.ofPattern("uuuuMMdd.HHmm", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
    private val client = Http.client(8)
    private const val horizon = 60 * 60_000L
    private const val block = 512
    private const val maxArchive = 3_000_000

    data class Archive(val name: String, val issuedAt: Long)
    data class Forecast(val validAt: Long, val png: ByteArray)

    suspend fun latest(now: Long): Archive? {
        val bucket = now / (5 * 60_000L)
        val response = Http.getOrNull("$directory?v=$bucket", client = client)?.takeIf { it.ok } ?: return null
        return withContext(Dispatchers.Default) { latestIn(response.text, now) }
    }

    suspend fun frames(run: Archive): List<Forecast> {
        if (archive.matchEntire(run.name) == null) return emptyList()
        val response = Http.getOrNull(directory + run.name, client = client)?.takeIf { it.ok } ?: return emptyList()
        return readArchive(run, response.body)
    }

    internal fun latestIn(index: String, now: Long): Archive? = archive.findAll(index)
        .mapNotNull { match -> utc(match.groupValues[1])?.let { Archive(match.value, it) } }
        .filter { now - it.issuedAt in 0 until horizon }
        .maxByOrNull { it.issuedAt }

    internal fun readArchive(run: Archive, bytes: ByteArray): List<Forecast> {
        if (bytes.size > maxArchive) return emptyList()
        val files = mutableListOf<Forecast>()
        var offset = 0
        while (offset + block <= bytes.size) {
            if (bytes[offset] == 0.toByte()) break
            val name = bytes.decodeToString(offset, offset + 100).substringBefore('\u0000').substringAfterLast('/')
            val size = bytes.decodeToString(offset + 124, offset + 136).substringBefore('\u0000').trim().toIntOrNull(8)
                ?: return emptyList()
            val start = offset + block
            if (size < 0 || size > bytes.size - start) return emptyList()
            val kind = bytes[offset + 156].toInt()
            val match = image.matchEntire(name)
            if ((kind == '0'.code || kind == 0) && match != null && size >= 24) {
                val time = utc(match.groupValues[1])
                val minutes = match.groupValues[2].toLong()
                if (time == run.issuedAt + minutes * 60_000L &&
                    bytes[start] == 0x89.toByte() && bytes.decodeToString(start + 1, start + 4) == "PNG") {
                    files += Forecast(time, bytes.copyOfRange(start, start + size))
                }
            }
            offset = start + ((size + block - 1) / block) * block
        }
        return files.distinctBy { it.validAt }.sortedBy { it.validAt }
    }

    private fun utc(value: String): Long? = runCatching {
        LocalDateTime.parse(value, format).toInstant(ZoneOffset.UTC).toEpochMilli()
    }.getOrNull()
}
