package app.kite.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.kite.KType
import app.kite.core.TransitProviderId
import app.kite.core.TransitRealtimeKind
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
