package app.kite.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.kite.KType
import app.kite.core.TransitLeg
import app.kite.core.TransitProviderId
import app.kite.core.TransitRealtimeKind
import app.kite.core.Transitous
import app.kite.kt
import app.kite.secondaryText

internal fun transitProviderName(provider: TransitProviderId): String = when (provider) {
    TransitProviderId.OBEHY_MOTIS, TransitProviderId.OBEHY_API -> "Oběhy.cz"
    TransitProviderId.TRANSITOUS -> "Transitous"
    TransitProviderId.GOOGLE -> kt("Google Maps", "Mapy Google")
    TransitProviderId.OFFLINE -> kt("Saved timetable", "Uložený jízdní řád")
}

@Composable
internal fun TransitSourceFooter(provider: TransitProviderId, fallback: Boolean = false,
                                additional: List<TransitProviderId> = emptyList()) {
    val source = (listOf(provider) + additional).distinct().map { transitProviderName(it) }.distinct().joinToString(" + ")
    Text(
        if (fallback) kt("$source · fallback source", "$source · záložní zdroj") else source,
        Modifier.padding(vertical = 4.dp), color = secondaryText, fontSize = KType.caption,
    )
}

internal fun transitRealtimeLabel(kind: TransitRealtimeKind): String = when (kind) {
    TransitRealtimeKind.LIVE_GPS -> kt("Live GPS", "Živá GPS")
    TransitRealtimeKind.ESTIMATED -> kt("Estimated", "Odhad")
    TransitRealtimeKind.STALE -> kt("Last known", "Poslední známý údaj")
    TransitRealtimeKind.SCHEDULED -> kt("Timetable", "Jízdní řád")
}

/** What the right-hand side of a departure row says: minutes for the next hour, "now", or the clock time. */
data class DepartureCountdown(val minutes: Int, val isNow: Boolean, val isClock: Boolean)

internal fun departureCountdown(timeMs: Long, nowMs: Long): DepartureCountdown {
    val minutes = kotlin.math.ceil((timeMs - nowMs) / 60_000.0).toInt()
    return DepartureCountdown(minutes, isNow = minutes <= 0, isClock = minutes >= 60)
}

internal fun DepartureCountdown.label(nowText: String, minutesText: (Int) -> String, clockText: String): String = when {
    isNow -> nowText
    isClock -> clockText
    else -> minutesText(minutes)
}

/** Czech or English name of a transit mode for section titles. */
internal fun transitModeTitle(vehicle: TransitLeg.Vehicle): String = when (vehicle) {
    TransitLeg.Vehicle.BUS -> kt("Buses", "Autobusy")
    TransitLeg.Vehicle.TROLLEYBUS -> kt("Trolleybuses", "Trolejbusy")
    TransitLeg.Vehicle.TRAIN -> kt("Trains", "Vlaky")
    TransitLeg.Vehicle.TRAM -> kt("Trams", "Tramvaje")
    TransitLeg.Vehicle.METRO -> kt("Metro", "Metro")
    TransitLeg.Vehicle.FERRY -> kt("Ferries", "Přívozy")
    TransitLeg.Vehicle.WALK -> kt("Walking", "Chůze")
    TransitLeg.Vehicle.OTHER -> kt("Other", "Ostatní")
}

/** One line of a line badge's secondary text: platform, clock time, delay. */
internal fun departureDetails(row: Transitous.Departure, nowMs: Long, clock: (Long) -> String): String {
    val parts = mutableListOf<String>()
    row.platform?.takeIf(String::isNotBlank)?.let { parts += kt("Platform $it", "nást. $it") }
    parts += clock(row.time)
    // The delay is not repeated here: the row gives it a line and a colour of its own.
    if (row.stale) parts += transitRealtimeLabel(TransitRealtimeKind.STALE)
    return parts.joinToString(" · ")
}
