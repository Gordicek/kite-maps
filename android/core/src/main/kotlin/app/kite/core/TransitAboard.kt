package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Publiť-inspired "I'm already on board" ("Už jedu ve spoji") engine:
 * discovers vehicles currently within ~400 m of the user and plans the rest
 * of the journey directly from the moving vehicle.
 */
object TransitAboard {
    const val DEFAULT_RADIUS_METERS = 420.0

    data class Candidate(
        val id: String,
        val line: String,
        val mode: String,
        val vehicle: TransitLeg.Vehicle,
        val headsign: String?,
        val position: LatLng,
        val distanceMeters: Double,
        val delayMinutes: Int?,
        val realTime: Boolean,
        val tripId: String?,
        val provider: TransitProviderId,
    )

    /** Finds moving transit vehicles within [radiusMeters] (~400 m) of [at]. */
    suspend fun findNearby(
        at: LatLng,
        preferred: CzechTransitSource,
        radiusMeters: Double = DEFAULT_RADIUS_METERS,
    ): List<Candidate> = coroutineScope {
        val box = OutdoorData.bounds(at, radiusMeters + 160.0)
        val obehyDeferred = async {
            if (!TransitRouter.prefersObehy(preferred) || !CzechGeography.isInCzechia(at) || ObehyApi.isRateLimited()) {
                emptyList()
            } else {
                val cells = ObehyVehicleGrid.cellsFor(box) { false }.take(4)
                val rows = cells.map { cell ->
                    async {
                        try {
                            ObehyApi.liveVehicles(cell.key).orEmpty()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }.awaitAll().flatten()
                ObehyVehicleGrid.mergeVehicles(rows)
            }
        }
        val motisClients = TransitRouter.nearbyMotis(at, preferred)
        val motisDeferred = async {
            var rows: List<Pair<TransitProviderId, ObehyVehicle>> = emptyList()
            for (client in motisClients) {
                if (client.coolingDown()) continue
                val found = try {
                    client.mapLiveVehicles(box, 15)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (!found.isNullOrEmpty()) {
                    rows = found.map { client.provider to it }
                    break
                }
            }
            rows
        }
        val obehyRows = obehyDeferred.await()
        val motisRows = motisDeferred.await()
        val now = System.currentTimeMillis()
        val candidates = LinkedHashMap<String, Candidate>()
        // Index MOTIS vehicles first because they always carry a routable tripId.
        for ((prov, v) in motisRows) {
            val pos = v.position ?: continue
            val dist = at.distanceTo(pos)
            if (dist > radiusMeters) continue
            val line = v.line?.trim().orEmpty()
            if (line.isEmpty() && v.tripId.isNullOrBlank()) continue
            val veh = TransitLeg.Vehicle.of(v.mode)
            val key = v.tripId ?: "${v.mode}:$line:${v.headsign.orEmpty()}"
            candidates[key] = Candidate(
                id = v.id,
                line = line.ifEmpty { veh.name },
                mode = v.mode,
                vehicle = veh,
                headsign = v.headsign,
                position = pos,
                distanceMeters = dist,
                delayMinutes = v.delay?.let { it / 60 },
                realTime = v.source?.endsWith("-rt") == true,
                tripId = v.tripId,
                provider = prov,
            )
        }
        // Merge Oběhy live GPS vehicles (enrich matching MOTIS candidates with GPS distance, or add as standalone).
        for (v in obehyRows) {
            val pos = v.position ?: continue
            if (now - v.reportedAt > 5 * 60_000L) continue
            val dist = at.distanceTo(pos)
            if (dist > radiusMeters) continue
            val line = v.line?.trim().orEmpty()
            val veh = TransitLeg.Vehicle.of(v.mode)
            val matchKey = candidates.entries.firstOrNull { (_, existing) ->
                existing.line.equals(line, ignoreCase = true) && existing.vehicle == veh &&
                    existing.position.distanceTo(pos) <= 500.0
            }?.key
            if (matchKey != null) {
                val existing = candidates[matchKey]!!
                candidates[matchKey] = existing.copy(
                    position = pos,
                    distanceMeters = dist,
                    realTime = true,
                    delayMinutes = v.delay?.let { it / 60 } ?: existing.delayMinutes,
                    headsign = existing.headsign ?: v.headsign,
                )
            } else {
                val key = "obehy:${v.id}"
                candidates[key] = Candidate(
                    id = v.id,
                    line = line.ifEmpty { veh.name },
                    mode = v.mode,
                    vehicle = veh,
                    headsign = v.headsign,
                    position = pos,
                    distanceMeters = dist,
                    delayMinutes = v.delay?.let { it / 60 },
                    realTime = true,
                    tripId = v.tripId,
                    provider = TransitProviderId.OBEHY_MOTIS,
                )
            }
        }
        candidates.values.sortedWith(compareBy<Candidate>({ it.tripId == null }, { it.distanceMeters })).take(12)
    }

    /**
     * Plans the rest of the trip to [destination] assuming the user is currently riding [candidate].
     * Slices the active vehicle leg from the current/upcoming stop and chains the fastest onward route.
     */
    suspend fun planFromVehicle(
        candidate: Candidate,
        userAt: LatLng,
        destination: LatLng,
        options: TransitOptions,
        preferred: CzechTransitSource,
        noGoogle: Boolean,
    ): TransitTrip? = withContext(Dispatchers.Default) {
        val now = System.currentTimeMillis()
        val fullLeg = resolveFullLeg(candidate, preferred)
        if (fullLeg == null || fullLeg.calls.size < 2) {
            // Fallback: plan directly from user's live position if trip stops couldn't be resolved.
            return@withContext TransitRouter.planMotisChain(
                from = userAt, to = destination, timeMillis = now, arriveBy = false,
                options = options, preferred = preferred, noGoogle = noGoogle, cursor = null,
            ).trips.firstOrNull()
        }
        val calls = fullLeg.calls
        // Locate where the user currently is along this vehicle's stop sequence.
        val nearestIdx = calls.indices.minByOrNull { calls[it].at.distanceTo(userAt) } ?: 0
        val nextIdx = (nearestIdx until calls.size).firstOrNull { idx ->
            val t = calls[idx].departure ?: calls[idx].arrival
            t == null || t >= now - 45_000L
        } ?: nearestIdx
        if (nextIdx >= calls.lastIndex) {
            return@withContext TransitRouter.planMotisChain(
                from = calls.last().at, to = destination, timeMillis = now, arriveBy = false,
                options = options, preferred = preferred, noGoogle = noGoogle, cursor = null,
            ).trips.firstOrNull()
        }
        val remainingCalls = calls.subList(nextIdx, calls.size)
        // Check if this vehicle already reaches close to destination (direct ride!).
        val bestDirectOffset = remainingCalls.indices.minByOrNull { remainingCalls[it].at.distanceTo(destination) } ?: 0
        val bestDirectDist = remainingCalls[bestDirectOffset].at.distanceTo(destination)
        val bestCandidates = mutableListOf<TransitTrip>()
        if (bestDirectDist <= 550.0) {
            val exitIdx = nextIdx + bestDirectOffset
            val ride = sliceLeg(fullLeg, nextIdx, exitIdx, userAt, now)
            val exitCall = calls[exitIdx]
            val walkSecs = (bestDirectDist / 1.25).coerceAtLeast(30.0)
            val exitTime = ride.arrive ?: (now + (ride.durationSeconds * 1000).toLong())
            val walkLeg = if (bestDirectDist > 35.0) TransitLeg(
                isWalk = true, mode = "WALK", line = "", headsign = null,
                fromName = exitCall.name, toName = "END",
                depart = exitTime, arrive = exitTime + (walkSecs * 1000).toLong(),
                durationSeconds = walkSecs, distanceMeters = bestDirectDist,
                stops = 0, path = listOf(exitCall.at, destination),
            ) else null
            val legs = listOfNotNull(ride, walkLeg)
            val totalDur = legs.sumOf { it.durationSeconds }
            bestCandidates += TransitTrip(
                depart = legs.first().depart,
                arrive = legs.last().arrive,
                durationSeconds = totalDur,
                transfers = 0,
                legs = legs,
                id = "aboard:${candidate.id}:direct",
                provider = fullLeg.provider,
            )
        }
        // Pick up to 3 promising transfer stops ahead: next stop, closest-to-destination stop, and one mid stop.
        val transferOffsets = linkedSetOf(0, bestDirectOffset)
        if (remainingCalls.size > 3) transferOffsets += (remainingCalls.size / 2)
        val planned = coroutineScope {
            transferOffsets.take(3).map { offset ->
                async {
                    val exitIdx = nextIdx + offset
                    val exitCall = calls[exitIdx]
                    val departAt = (exitCall.arrival ?: exitCall.departure ?: now) + 60_000L
                    val onward = try {
                        TransitRouter.planMotisChain(
                            from = exitCall.at,
                            to = destination,
                            timeMillis = departAt,
                            arriveBy = false,
                            options = options,
                            preferred = preferred,
                            noGoogle = noGoogle,
                            cursor = null,
                        ).trips.firstOrNull { it.legs.isNotEmpty() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    } ?: return@async null
                    val ride = sliceLeg(fullLeg, nextIdx, exitIdx, userAt, now)
                    val combinedLegs = listOf(ride) + onward.legs
                    val depart = ride.depart ?: now
                    val arrive = onward.arrive ?: (depart + (combinedLegs.sumOf { it.durationSeconds } * 1000).toLong())
                    val totalDur = ((arrive - depart) / 1000.0).coerceAtLeast(combinedLegs.sumOf { it.durationSeconds })
                    val ridesCount = combinedLegs.count { !it.isWalk }
                    TransitTrip(
                        depart = depart,
                        arrive = arrive,
                        durationSeconds = totalDur,
                        transfers = (ridesCount - 1).coerceAtLeast(0),
                        legs = combinedLegs,
                        id = "aboard:${candidate.id}:$exitIdx:${onward.id}",
                        provider = onward.provider,
                    )
                }
            }.awaitAll().filterNotNull()
        }
        bestCandidates += planned
        bestCandidates.minByOrNull { it.arrive ?: Long.MAX_VALUE }
    }

    private suspend fun resolveFullLeg(candidate: Candidate, preferred: CzechTransitSource): TransitLeg? {
        val tripId = candidate.tripId ?: return null
        val clients = buildList {
            add(TransitRouter.motisFor(candidate.provider))
            for (c in TransitRouter.nearbyMotis(candidate.position, preferred)) {
                if (c !in this) add(c)
            }
            if (TransitousClient !in this) add(TransitousClient)
        }
        for (client in clients) {
            if (client.coolingDown()) continue
            val leg = try {
                client.fetchTripLeg(tripId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (leg != null) return leg
        }
        return null
    }

    private fun sliceLeg(full: TransitLeg, fromIdx: Int, toIdx: Int, userAt: LatLng, now: Long): TransitLeg {
        val safeFrom = fromIdx.coerceIn(0, full.calls.lastIndex)
        val safeTo = toIdx.coerceIn(safeFrom, full.calls.lastIndex)
        val subCalls = full.calls.subList(safeFrom, safeTo + 1)
        val startCall = subCalls.first()
        val endCall = subCalls.last()
        val subPath = if (full.path.size >= 2) {
            val cum = Geo.cumulative(full.path)
            val startAlong = Geo.project(userAt, full.path, cum).along.coerceAtMost(Geo.project(startCall.at, full.path, cum).along)
            val endAlong = Geo.project(endCall.at, full.path, cum).along
            if (endAlong > startAlong + 10.0) Geo.slice(full.path, startAlong, endAlong, cum)
            else subCalls.map { it.at }
        } else subCalls.map { it.at }
        val depart = startCall.departure ?: startCall.arrival ?: now
        val arrive = endCall.arrival ?: endCall.departure ?: (depart + 120_000L)
        val dur = ((arrive - depart) / 1000.0).coerceAtLeast(30.0)
        return full.copy(
            fromName = startCall.name,
            toName = endCall.name,
            depart = depart,
            arrive = arrive,
            durationSeconds = dur,
            distanceMeters = Geo.length(subPath),
            stops = (subCalls.size - 1).coerceAtLeast(0),
            path = if (subPath.size >= 2) subPath else listOf(userAt, endCall.at),
            calls = subCalls,
        )
    }
}
