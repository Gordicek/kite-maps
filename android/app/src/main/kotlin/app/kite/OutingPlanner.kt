package app.kite

import app.kite.core.*
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil

internal object OutingPlanner {
    data class Draft(
        val title: String,
        val request: AssistantOuting.Request,
        val start: Place,
        val finish: Place?,
        val visits: List<AssistantOuting.Candidate>,
        val candidatePool: List<Place> = emptyList(),
        val intro: String = "",
        val tips: List<String> = emptyList(),
    ) {
        fun points(): List<Place> = listOf(start) + visits.map { it.place } + listOfNotNull(finish)
    }

    data class Visit(
        val candidate: AssistantOuting.Candidate,
        val arrival: LocalDateTime,
        val opening: AssistantOuting.Opening,
        val legSeconds: Double = 0.0,
        val legDistance: Double = 0.0,
    )
    data class Measured(
        val draft: Draft,
        val visits: List<Visit>,
        val finishAt: LocalDateTime,
        val distance: Double,
        val finishLegSeconds: Double = 0.0,
        val finishLegDistance: Double = 0.0,
    ) {
        val totalMinutes get() = Duration.between(draft.request.departure, finishAt).toMinutes()
        fun savedPlan() = SavedPlan(draft.title, draft.points(), draft.request.mode, outing = SavedOuting(
            draft.request.departure.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            totalMinutes.toInt(), visits.map { it.candidate.visitMinutes }))
    }

    class Unavailable(val problem: Problem) : Exception()
    enum class Problem { ORIGIN, DESTINATION, NO_PLACES, NO_ROUTE }
    private data class Leg(val seconds: Double, val distance: Double)
    private data class LegKey(val a: LatLng, val b: LatLng, val mode: TravelMode, val engine: RouteEngine,
                              val avoidHighways: Boolean, val avoidTolls: Boolean, val google: Boolean)

    /** Keeps routing results while the user moves or removes stops in one planner. */
    class Calculator {
        private val legs = mutableMapOf<LegKey, Leg>()

        suspend fun measure(draft: Draft): Measured = coroutineScope {
            val mode = draft.request.mode
            val engine = AppSettings.routeEngine(mode)
            val gate = Semaphore(3)
            val token = AppSettings.activeMapboxToken
            val distances = draft.points().zipWithNext().map { (a, b) ->
                async {
                    val car = mode == TravelMode.DRIVE
                    val key = LegKey(a.location, b.location, mode, engine, car && AppSettings.avoidHighways,
                        car && AppSettings.avoidTolls, !AppSettings.noGoogle)
                    if (a.location.distanceTo(b.location) < 12.0) return@async Leg(0.0, 0.0)
                    legs[key] ?: gate.withPermit {
                        val route = withTimeoutOrNull(12_000) {
                            Directions.routes(key.a, key.b, mode, avoidHighways = key.avoidHighways, avoidTolls = key.avoidTolls,
                                useGoogle = key.google, mapboxToken = token, engine = engine).routes.firstOrNull()
                        } ?: throw Unavailable(Problem.NO_ROUTE)
                        val leg = Leg(route.typicalSeconds, route.distanceMeters)
                        legs[key] = leg
                        leg
                    }
                }
            }.awaitAll()
            var at = draft.request.departure
            val visits = draft.visits.mapIndexed { i, candidate ->
                val leg = distances[i]
                at = at.plusSeconds(ceil(leg.seconds).toLong())
                val end = at.plusMinutes(candidate.visitMinutes.toLong())
                Visit(candidate, at, AssistantOuting.opening(candidate.place, at, end), leg.seconds, leg.distance).also { at = end }
            }
            val finishLeg = if (draft.finish != null && distances.size > draft.visits.size) distances.last() else Leg(0.0, 0.0)
            if (draft.finish != null) at = at.plusSeconds(ceil(finishLeg.seconds).toLong())
            Measured(draft, visits, at, distances.sumOf { it.distance }, finishLeg.seconds, finishLeg.distance)
        }
    }

    private fun qualityScore(place: Place, start: LatLng, radius: Double): Double {
        val dist = start.distanceTo(place.location)
        val rating = (place.rating ?: 3.8) / 5.0
        val pop = kotlin.math.ln(((place.reviewCount ?: 15) + 10).toDouble()) / 8.0
        val proximity = (1.0 - (dist / (radius * 1.4)).coerceIn(0.0, 1.0)) * 0.45
        return rating * 0.55 + pop * 0.35 + proximity
    }

    suspend fun find(profile: AiProfile, input: String, viewport: LatLng, here: LatLng?, source: SearchSource,
                     language: String, now: LocalDateTime): Draft {
        val request = AssistantOuting.understand(profile, input, language, now)
        val seed = here ?: viewport
        val area = request.area?.let { resolve(it, seed, source, 450_000.0) }
        val center = area?.location ?: seed
        val start = request.start?.let { resolve(it, center, source, 120_000.0) ?: throw Unavailable(Problem.ORIGIN) }
            ?: area ?: if (request.area != null) throw Unavailable(Problem.ORIGIN)
            else Place("outing:${seed.lat},${seed.lng}", if (here != null) kt("My location", "Moje poloha") else kt("Map centre", "Střed mapy"), seed, "pin")
        val finish = request.finish?.let { resolve(it, start.location, source, 120_000.0) ?: throw Unavailable(Problem.DESTINATION) }
            ?: start.takeIf { request.loop }
        val radius = when (request.mode) {
            TravelMode.WALK -> (request.budgetMinutes * 20.0).coerceIn(1_500.0, 9_000.0)
            TravelMode.BIKE -> (request.budgetMinutes * 53.0).coerceIn(3_000.0, 24_000.0)
            TravelMode.DRIVE -> (request.budgetMinutes * 175.0).coerceIn(8_000.0, 65_000.0)
        }
        val options = coroutineScope {
            request.terms.map { term -> async {
                lookup(term, start.location, source, radius * 2)
                    .asSequence().filter { it.location.distanceTo(start.location) <= radius && !it.permanentlyClosed }
                    .sortedByDescending { qualityScore(it, start.location, radius) }.take(7).toList()
            } }.awaitAll()
        }
        val places = options.flatten().fold(mutableListOf<Place>()) { result, place ->
            if (!place.sameResult(start) && (finish == null || !place.sameResult(finish)) && result.none { it.sameResult(place) }) result += place
            result
        }
        if (places.isEmpty()) throw Unavailable(Problem.NO_PLACES)
        val selection = try {
            withTimeoutOrNull(18_000) {
                AssistantOuting.chooseWithGuide(profile, input, places, start, request, finish, language)
            } ?: AssistantOuting.Selection(emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            AssistantOuting.Selection(emptyList())
        }
        val fallback = options.mapNotNull { list -> list.firstOrNull { it in places } }.distinctBy { it.id }
        val suggested = selection.stops.ifEmpty {
            (fallback + places).distinctBy { it.id }.take(3).map { AssistantOuting.Candidate(it, 35) }
        }
        val title = area?.name ?: request.area ?: kt("Day trip", "Jednodenní výlet")
        return Draft(title, request, start, finish, suggested, candidatePool = places, intro = selection.intro, tips = selection.tips)
    }

    /** Conversational follow-up edit of an existing outing draft (e.g. "keep the castle, swap museum for lunch"). */
    suspend fun refine(
        profile: AiProfile,
        draft: Draft,
        instruction: String,
        source: SearchSource,
        language: String,
    ): Draft {
        val parsed = runCatching {
            withTimeoutOrNull(7_000) { MapAssistant.parse(profile, instruction, language) }
        }.getOrNull()
        val extra = if (parsed != null && parsed.terms.isNotEmpty()) {
            val radius = when (draft.request.mode) {
                TravelMode.WALK -> (draft.request.budgetMinutes * 20.0).coerceIn(1_500.0, 9_000.0)
                TravelMode.BIKE -> (draft.request.budgetMinutes * 53.0).coerceIn(3_000.0, 24_000.0)
                TravelMode.DRIVE -> (draft.request.budgetMinutes * 175.0).coerceIn(8_000.0, 65_000.0)
            }
            coroutineScope {
                parsed.terms.take(2).map { term ->
                    async {
                        lookup(term, draft.start.location, source, radius * 2)
                            .asSequence()
                            .filter { it.location.distanceTo(draft.start.location) <= radius && !it.permanentlyClosed }
                            .sortedByDescending { qualityScore(it, draft.start.location, radius) }
                            .take(6).toList()
                    }
                }.awaitAll().flatten()
            }
        } else emptyList()
        val pool = (draft.candidatePool + extra).distinctBy { it.id }
        val updated = withTimeoutOrNull(18_000) {
            AssistantOuting.refineWithGuide(profile, instruction, draft.visits, pool, draft.start, draft.request, draft.finish, language)
        } ?: AssistantOuting.Selection(emptyList())
        if (updated.stops.isEmpty()) throw Unavailable(Problem.NO_PLACES)
        return draft.copy(
            visits = updated.stops,
            candidatePool = pool,
            intro = updated.intro.ifBlank { draft.intro },
            tips = updated.tips.ifEmpty { draft.tips },
        )
    }

    private suspend fun resolve(name: String, center: LatLng, source: SearchSource, span: Double): Place? {
        val folded = Place.fold(name)
        val candidates = lookup(name, center, source, span)
        return candidates.firstOrNull {
            val label = Place.fold(it.name.substringBefore(','))
            label == folded || label.startsWith("$folded ") || label.endsWith(" $folded")
        } ?: candidates.firstOrNull {
            val label = Place.fold(it.name)
            folded in label || label in folded
        }
    }

    private suspend fun lookup(term: String, center: LatLng, source: SearchSource, span: Double): List<Place> = coroutineScope {
        suspend fun bounded(block: suspend () -> List<Place>): List<Place> = try {
            withTimeoutOrNull(6_500) { block() }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val osm = async { if (source == SearchSource.GOOGLE) emptyList() else bounded { OpenPlaceSearch.search(term, center, span) } }
        val google = async { if (source == SearchSource.OSM) emptyList() else bounded { GoogleClient.shared.quickSearch(term, center, span) } }
        OutdoorData.combine(google.await(), osm.await()).filter { it.location.isWebMercatorCoordinate() }
    }
}
