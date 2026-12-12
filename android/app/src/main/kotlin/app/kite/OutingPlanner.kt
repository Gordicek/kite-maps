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
        val transitMode: Boolean = false,
    ) {
        fun points(): List<Place> = listOf(start) + visits.map { it.place } + listOfNotNull(finish)

        /** Recalculates the remainder of the itinerary starting from the chosen stop ("I'm already here"). */
        fun startFromStop(visitIndex: Int, now: LocalDateTime = LocalDateTime.now()): Draft? {
            val picked = visits.getOrNull(visitIndex) ?: return null
            val remaining = visits.drop(visitIndex + 1)
            if (remaining.isEmpty() && finish == null) return null
            return copy(
                request = request.copy(departure = now.withSecond(0).withNano(0)),
                start = picked.place,
                visits = remaining,
            )
        }
    }

    data class Visit(
        val candidate: AssistantOuting.Candidate,
        val arrival: LocalDateTime,
        val opening: AssistantOuting.Opening,
        val legSeconds: Double = 0.0,
        val legDistance: Double = 0.0,
        val transitTrip: TransitTrip? = null,
    )
    data class Measured(
        val draft: Draft,
        val visits: List<Visit>,
        val finishAt: LocalDateTime,
        val distance: Double,
        val finishLegSeconds: Double = 0.0,
        val finishLegDistance: Double = 0.0,
        val finishTransitTrip: TransitTrip? = null,
        val combinedTransitTrip: TransitTrip? = null,
    ) {
        val totalMinutes get() = Duration.between(draft.request.departure, finishAt).toMinutes()
        fun savedPlan() = SavedPlan(
            name = draft.title,
            points = draft.points(),
            mode = draft.request.mode,
            transit = draft.transitMode,
            transitDeparture = combinedTransitTrip?.depart,
            transitLines = combinedTransitTrip?.savedLineKeys().orEmpty(),
            offlineTrip = combinedTransitTrip,
            outing = SavedOuting(
                draft.request.departure.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                totalMinutes.toInt(),
                visits.map { it.candidate.visitMinutes },
            ),
        )
    }

    class Unavailable(val problem: Problem) : Exception()
    enum class Problem { ORIGIN, DESTINATION, NO_PLACES, NO_ROUTE }
    private data class Leg(val seconds: Double, val distance: Double, val transitTrip: TransitTrip? = null)
    private data class LegKey(val a: LatLng, val b: LatLng, val mode: TravelMode, val engine: RouteEngine,
                              val avoidHighways: Boolean, val avoidTolls: Boolean, val google: Boolean)

    /** Keeps routing results while the user moves or removes stops in one planner. */
    class Calculator {
        private val legs = mutableMapOf<LegKey, Leg>()

        private suspend fun walkFallbackTrip(a: Place, b: Place, departMs: Long): Leg {
            val walkEngine = AppSettings.routeEngine(TravelMode.WALK)
            val route = withTimeoutOrNull(10_000) {
                Directions.routes(
                    a.location, b.location, TravelMode.WALK,
                    useGoogle = !AppSettings.noGoogle, mapboxToken = AppSettings.activeMapboxToken, engine = walkEngine,
                ).routes.firstOrNull()
            }
            val dist = route?.distanceMeters ?: a.location.distanceTo(b.location)
            val secs = route?.typicalSeconds ?: (dist / 1.35).coerceAtLeast(30.0)
            val arriveMs = departMs + ceil(secs * 1000.0).toLong()
            val walkLeg = TransitLeg(
                isWalk = true,
                mode = "WALK",
                fromName = a.name,
                toName = b.name,
                depart = departMs,
                arrive = arriveMs,
                durationSeconds = secs,
                distanceMeters = dist,
                path = route?.polyline?.takeIf { it.size >= 2 } ?: listOf(a.location, b.location),
                walkSteps = route?.maneuvers.orEmpty(),
            )
            return Leg(secs, dist, TransitTrip(departMs, arriveMs, secs, 0, listOf(walkLeg)))
        }

        private suspend fun measureTransit(draft: Draft): Measured {
            val zone = ZoneId.systemDefault()
            var at = draft.request.departure
            val visits = mutableListOf<Visit>()
            val allLegs = mutableListOf<TransitLeg>()
            var totalDistance = 0.0
            var cursorPlace = draft.start

            suspend fun planLeg(from: Place, to: Place, departAt: LocalDateTime): Leg {
                val departMs = departAt.atZone(zone).toInstant().toEpochMilli()
                val straight = from.location.distanceTo(to.location)
                if (straight < 12.0) return Leg(0.0, 0.0, null)
                if (straight < 320.0) return walkFallbackTrip(from, to, departMs)
                val motis = withTimeoutOrNull(12_000) {
                    TransitRouter.planMotisChain(
                        from.location, to.location, timeMillis = departMs, arriveBy = false,
                        options = TransitOptions(), preferred = AppSettings.czechTransitSource,
                        noGoogle = AppSettings.noGoogle, cursor = null,
                    )
                }
                val best = motis?.trips?.firstOrNull()
                if (best != null && best.legs.isNotEmpty()) {
                    val legDist = best.legs.sumOf { l ->
                        if (l.distanceMeters > 0.0) l.distanceMeters else Geo.length(l.path)
                    }.coerceAtLeast(straight)
                    val waitSec = best.depart?.let { ((it - departMs) / 1000.0).coerceAtLeast(0.0) } ?: 0.0
                    val totalSec = (waitSec + best.durationSeconds).coerceAtLeast(best.durationSeconds)
                    return Leg(totalSec, legDist, best)
                }
                return walkFallbackTrip(from, to, departMs)
            }

            for (candidate in draft.visits) {
                val leg = planLeg(cursorPlace, candidate.place, at)
                at = at.plusSeconds(ceil(leg.seconds).toLong())
                val end = at.plusMinutes(candidate.visitMinutes.toLong())
                visits += Visit(candidate, at, AssistantOuting.opening(candidate.place, at, end), leg.seconds, leg.distance, leg.transitTrip)
                leg.transitTrip?.let { allLegs += it.legs }
                totalDistance += leg.distance
                at = end
                cursorPlace = candidate.place
            }
            var finishSec = 0.0
            var finishDist = 0.0
            var finishTrip: TransitTrip? = null
            draft.finish?.let { finishPlace ->
                val leg = planLeg(cursorPlace, finishPlace, at)
                finishSec = leg.seconds
                finishDist = leg.distance
                finishTrip = leg.transitTrip
                leg.transitTrip?.let { allLegs += it.legs }
                totalDistance += leg.distance
                at = at.plusSeconds(ceil(leg.seconds).toLong())
            }
            val combined = if (allLegs.isNotEmpty()) {
                val dep = allLegs.firstNotNullOfOrNull { it.depart }
                val arr = allLegs.lastOrNull { it.arrive != null }?.arrive
                val dur = if (dep != null && arr != null && arr > dep) (arr - dep) / 1000.0
                    else allLegs.sumOf { it.durationSeconds }
                val rides = allLegs.count { !it.isWalk }
                TransitTrip(
                    depart = dep,
                    arrive = arr,
                    durationSeconds = dur,
                    transfers = (rides - 1).coerceAtLeast(0),
                    legs = allLegs,
                    provider = visits.firstNotNullOfOrNull { it.transitTrip?.provider } ?: TransitProviderId.TRANSITOUS,
                )
            } else null
            return Measured(draft, visits, at, totalDistance, finishSec, finishDist, finishTrip, combined)
        }

        suspend fun measure(draft: Draft): Measured = coroutineScope {
            if (draft.transitMode) return@coroutineScope measureTransit(draft)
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

    internal fun matchPersonalPlace(raw: String): Place? {
        val q = Place.fold(raw).trim()
        if (q.isEmpty()) return null
        val homeKeys = setOf("home", "domu", "doma", "domov", "my home", "moj domov", "mujdum")
        val workKeys = setOf("work", "prace", "do prace", "v praci", "office", "kancelar", "zamestnani")
        val parkKeys = setOf("parking", "parkovani", "auto", "moje auto", "my car", "parked car")
        if (q in homeKeys || q.endsWith(" domu") || q.startsWith("domu ")) AppSettings.home?.let { return it }
        if (q in workKeys || q.endsWith(" prace") || q.contains("do prace")) AppSettings.work?.let { return it }
        if (q in parkKeys) AppSettings.parking?.let { return it }
        val pool = AppSettings.placeShortcuts + AppSettings.saved
        return pool.firstOrNull { Place.fold(it.name) == q }
            ?: pool.firstOrNull { val n = Place.fold(it.name); n.length >= 3 && (n.contains(q) || q.contains(n)) }
    }

    internal fun corridorAnchors(start: LatLng, finish: LatLng, midpointOnly: Boolean): List<LatLng> {
        fun lerpAt(t: Double): LatLng = LatLng(
            start.lat + (finish.lat - start.lat) * t,
            start.lng + (finish.lng - start.lng) * t,
        )
        val total = start.distanceTo(finish)
        return when {
            midpointOnly -> listOf(lerpAt(0.50))
            total >= 35_000.0 -> listOf(lerpAt(0.35), lerpAt(0.50), lerpAt(0.65))
            else -> listOf(lerpAt(0.50))
        }
    }

    private fun termRelevanceBoost(place: Place, terms: List<String>, inputFolded: String): Double {
        val hay = Place.fold(listOfNotNull(place.name, place.category, place.editorialSummary).joinToString(" "))
        var boost = 0.0
        for (t in terms) {
            val folded = Place.fold(t)
            if (folded.length >= 3 && hay.contains(folded)) boost += 0.45
        }
        val wantsView = listOf("vyhlid", "rozhled", "viewpoint", "lookout", "panoram", "observat").any { inputFolded.contains(it) }
        if (wantsView) {
            val isView = listOf("vyhlid", "rozhled", "viewpoint", "lookout", "panoram", "observat", "tower", "skal", "vrch", "hill").any { hay.contains(it) }
            boost += if (isView) 0.75 else -0.45
        }
        return boost
    }

    private fun qualityScore(place: Place, anchor: LatLng, radius: Double, terms: List<String> = emptyList(), inputFolded: String = ""): Double {
        val dist = anchor.distanceTo(place.location)
        val rating = (place.rating ?: 3.8) / 5.0
        val pop = kotlin.math.ln(((place.reviewCount ?: 15) + 10).toDouble()) / 8.0
        val proximity = (1.0 - (dist / (radius * 1.4)).coerceIn(0.0, 1.0)) * 0.45
        return rating * 0.55 + pop * 0.35 + proximity + termRelevanceBoost(place, terms, inputFolded)
    }

    private suspend fun resolveWithPersonal(query: String, near: LatLng, source: SearchSource, maxMeters: Double): Place? =
        matchPersonalPlace(query) ?: resolve(query, near, source, maxMeters)

    suspend fun find(profile: AiProfile, input: String, viewport: LatLng, here: LatLng?, source: SearchSource,
                     language: String, now: LocalDateTime): Draft {
        val request = AssistantOuting.understand(profile, input, language, now)
        val inputFolded = Place.fold(input)
        val seed = here ?: viewport
        val area = request.area?.let { resolveWithPersonal(it, seed, source, 450_000.0) }
        val center = area?.location ?: seed
        val start = request.start?.let { resolveWithPersonal(it, center, source, 120_000.0) ?: throw Unavailable(Problem.ORIGIN) }
            ?: area ?: if (request.area != null) throw Unavailable(Problem.ORIGIN)
            else Place("outing:${seed.lat},${seed.lng}", if (here != null) kt("My location", "Moje poloha") else kt("Map centre", "Střed mapy"), seed, "pin")
        val finish = request.finish?.let { resolveWithPersonal(it, start.location, source, 350_000.0) ?: throw Unavailable(Problem.DESTINATION) }
            ?: start.takeIf { request.loop }
        val pointToPoint = finish != null && !request.loop && start.location.distanceTo(finish.location) > 2_500.0
        val midpointIntent = listOf("pulk", "polovin", "uprostred", "halfway", "midway", "middle").any { inputFolded.contains(it) }
        val totalDist = if (pointToPoint && finish != null) start.location.distanceTo(finish.location) else 0.0
        val anchors = if (pointToPoint && finish != null) corridorAnchors(start.location, finish.location, midpointIntent) else listOf(start.location)
        val radius = if (pointToPoint) {
            (totalDist * (if (midpointIntent) 0.24 else 0.30)).coerceIn(4_000.0, 35_000.0)
        } else {
            when (request.mode) {
                TravelMode.WALK -> (request.budgetMinutes * 20.0).coerceIn(1_500.0, 9_000.0)
                TravelMode.BIKE -> (request.budgetMinutes * 53.0).coerceIn(3_000.0, 24_000.0)
                TravelMode.DRIVE -> (request.budgetMinutes * 175.0).coerceIn(8_000.0, 65_000.0)
            }
        }
        val options = coroutineScope {
            request.terms.flatMap { term ->
                anchors.map { anchor ->
                    async {
                        lookup(term, anchor, source, radius * 2)
                            .asSequence()
                            .filter { p ->
                                if (p.permanentlyClosed) return@filter false
                                if (pointToPoint && finish != null) {
                                    val detour = start.location.distanceTo(p.location) + p.location.distanceTo(finish.location)
                                    val nearAnchor = p.location.distanceTo(anchor) <= radius * 1.35
                                    nearAnchor && detour <= totalDist * 1.65 + 8_000.0
                                } else {
                                    p.location.distanceTo(start.location) <= radius
                                }
                            }
                            .sortedByDescending { qualityScore(it, anchor, radius, request.terms, inputFolded) }
                            .take(7)
                            .toList()
                    }
                }
            }.awaitAll()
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
        val fallbackLimit = if (midpointIntent || (pointToPoint && request.terms.size == 1)) 1 else 3
        val fallback = options.mapNotNull { list -> list.firstOrNull { it in places } }.distinctBy { it.id }
        val suggested = selection.stops.ifEmpty {
            (fallback + places).distinctBy { it.id }.take(fallbackLimit).map { AssistantOuting.Candidate(it, 25) }
        }.let { list ->
            if (midpointIntent && list.size > 2) list.take(1) else list
        }
        val title = if (pointToPoint && finish != null) "${start.name} → ${finish.name}"
            else area?.name ?: request.area ?: kt("Day trip", "Jednodenní výlet")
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
