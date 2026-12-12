package app.kite.core

import kotlin.math.abs
import kotlin.math.roundToInt

object RouteWeather {
    data class Sample(val distance: Double, val time: Long, val at: LatLng, val arrival: Boolean)
    enum class RoadRisk { WET, ICE, SNOW }
    data class Forecast(
        val sample: Sample, val celsius: Int, val rainChance: Int?, val code: Int,
        val roadRisk: RoadRisk? = null,
    )

    internal fun roadRisk(temperature: Double, code: Int, precipitation: Double?, snowfall: Double?): RoadRisk? = when {
        code in setOf(56, 57, 66, 67) -> RoadRisk.ICE
        code in 71..77 || code in 85..86 || (snowfall ?: 0.0) >= 0.1 -> RoadRisk.SNOW
        (precipitation ?: 0.0) >= 0.2 && temperature <= 1.0 -> RoadRisk.ICE
        (precipitation ?: 0.0) >= 0.2 -> RoadRisk.WET
        else -> null
    }

    private val client = Http.client(9)

    internal fun samples(route: Route, departure: Long): List<Sample> {
        val line = route.polyline
        if (line.size < 2) return emptyList()
        val cumulative = Geo.cumulative(line)
        val total = cumulative.last()
        if (total <= 0.0) return emptyList()
        val legs = (total / 40_000).roundToInt().coerceIn(2, 6)
        return (0..legs).map { index ->
            val fraction = index.toDouble() / legs
            val distance = total * fraction
            Sample(distance, departure + (route.durationSeconds * fraction * 1000).toLong(),
                Geo.point(line, distance, cumulative), arrival = index == legs)
        }
    }

    suspend fun forecast(route: Route, departure: Long): List<Forecast>? {
        val schedule = samples(route, departure)
        if (schedule.isEmpty()) return emptyList()
        fun listCoordinate(select: (LatLng) -> Double) =
            schedule.joinToString(",") { String.format(java.util.Locale.ROOT, "%.4f", select(it.at)) }
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${listCoordinate { it.lat }}" +
            "&longitude=${listCoordinate { it.lng }}&timeformat=unixtime&timezone=GMT" +
            "&forecast_days=7&hourly=temperature_2m,precipitation_probability,weather_code,precipitation,snowfall"
        val response = Http.getOrNull(url, client = client)?.takeIf { it.ok } ?: return null
        return read(response.body, schedule)
    }

    /** Single-point hourly forecast at [at] for [departure] epoch millis (used by Voice AI when no route is active). */
    suspend fun pointForecast(at: LatLng, departure: Long): Forecast? {
        val lat = String.format(java.util.Locale.ROOT, "%.4f", at.lat)
        val lng = String.format(java.util.Locale.ROOT, "%.4f", at.lng)
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lng" +
            "&timeformat=unixtime&timezone=GMT&forecast_days=7" +
            "&hourly=temperature_2m,precipitation_probability,weather_code,precipitation,snowfall"
        val response = Http.getOrNull(url, client = client)?.takeIf { it.ok } ?: return null
        val root = Json.obj(response.body) ?: return null
        val hourly = root["hourly"].asMap() ?: return null
        val times = hourly["time"].asList().orEmpty()
        val seconds = departure / 1000
        val nearest = times.indices.minByOrNull { abs((times[it].num() ?: -1.0) - seconds) } ?: return null
        val epoch = times[nearest].num()?.toLong() ?: return null
        if (abs(epoch - seconds) > 5400) return null
        fun number(key: String) = hourly[key].asList()?.getOrNull(nearest).num()
        val temperature = number("temperature_2m") ?: return null
        val code = number("weather_code")?.toInt() ?: return null
        return Forecast(
            Sample(0.0, departure, at, arrival = true),
            temperature.roundToInt(),
            number("precipitation_probability")?.toInt(),
            code,
            roadRisk(temperature, code, number("precipitation"), number("snowfall")),
        )
    }

    internal fun read(data: ByteArray, schedule: List<Sample>): List<Forecast> {
        val rows = Json.parse(data).asList() ?: return emptyList()
        if (rows.size != schedule.size) return emptyList()
        return schedule.zip(rows).mapNotNull { (sample, result) ->
            val hourly = result.asMap()?.get("hourly").asMap() ?: return@mapNotNull null
            val times = hourly["time"].asList().orEmpty()
            val seconds = sample.time / 1000
            val nearest = times.indices.minByOrNull { abs((times[it].num() ?: -1.0) - seconds) } ?: return@mapNotNull null
            val epoch = times[nearest].num()?.toLong() ?: return@mapNotNull null
            if (abs(epoch - seconds) > 3600) return@mapNotNull null
            fun number(key: String) = hourly[key].asList()?.getOrNull(nearest).num()
            val temperature = number("temperature_2m") ?: return@mapNotNull null
            val code = number("weather_code")?.toInt() ?: return@mapNotNull null
            Forecast(sample, temperature.roundToInt(), number("precipitation_probability")?.toInt(), code,
                roadRisk(temperature, code, number("precipitation"), number("snowfall")))
        }
    }
}
