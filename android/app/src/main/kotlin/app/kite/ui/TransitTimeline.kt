package app.kite.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.*

@Composable
internal fun TransitTimeBar(trip: TransitTrip, live: Map<String, TransitLive>) {
    if (trip.legs.isEmpty()) return
    val dark = LocalDark.current
    val waitColor = secondaryText.copy(alpha = if (dark) 0.20f else 0.18f)
    val walkColor = secondaryText.copy(alpha = if (dark) 0.68f else 0.64f)
    val barData = remember(trip.id, trip.legs.size, live, walkColor, dark) {
        val colors = trip.legs.map { leg ->
            if (leg.isWalk) walkColor
            else {
                val rawHex = String.format("#%06X", leg.mapColor and 0xFFFFFF)
                Color(TransitColors.strokeColorInt(rawHex, dark))
            }
        }
        val durations = trip.legs.mapIndexed { i, leg ->
            val status = live[leg.tripId]
            val departure = status?.board?.departure ?: leg.depart
            val arrival = status?.exit?.arrival ?: leg.arrive
            val duration = if (departure != null && arrival != null && arrival > departure)
                (arrival - departure) / 1000.0 else leg.durationSeconds
            val wait = trip.boardingWait(i, live)?.seconds ?: 0.0
            wait to duration.coerceAtLeast(1.0)
        }
        val total = durations.sumOf { it.first + it.second }.coerceAtLeast(1.0)
        val description = trip.legs.zip(durations).joinToString(", ") { (leg, time) ->
            val movement = if (leg.isWalk) kt("Walk", "Pěšky") else leg.line.ifBlank { leg.vehicle.name.lowercase() }
            val wait = if (time.first >= 60) kt("Wait ${Fmt.duration(time.first)}, ", "Čekání ${Fmt.duration(time.first)}, ") else ""
            "$wait$movement ${Fmt.duration(time.second)}"
        }
        Triple(colors, durations, total to description)
    }
    val (colors, durations, meta) = barData
    val (total, description) = meta
    Canvas(Modifier.fillMaxWidth().height(13.dp).clip(RoundedCornerShape(6.dp))
        .semantics { contentDescription = description }.background(waitColor)) {
        var offset = 0.0
        durations.forEachIndexed { index, (wait, duration) ->
            offset += wait
            val start = (offset / total * size.width).toFloat()
            val width = (duration / total * size.width).toFloat()
            drawRect(colors[index], topLeft = Offset(start, if (trip.legs[index].isWalk) size.height * 0.27f else 0f),
                size = Size(width, if (trip.legs[index].isWalk) size.height * 0.46f else size.height))
            offset += duration
        }
    }
}

@Composable
internal fun TransitTransferNotes(trip: TransitTrip, live: Map<String, TransitLive>, fromLeg: Int = 0) {
    val pace = AppSettings.learnedWalkingPace
    val risks = remember(trip.id, live, pace, fromLeg) {
        trip.transferWarnings(live, pace).filter { it.afterLeg >= fromLeg }.take(2)
    }
    for (risk in risks) {
        val color = if (risk.kind == TransferTiming.Kind.TIGHT) {
            if (LocalDark.current) Color(0xFFFFCE85) else Color(0xFF82500F)
        } else if (LocalDark.current) Vela.closedDark else Vela.closed
        val text = when (risk.kind) {
            TransferTiming.Kind.CANCELLED -> kt("Service cancelled near ${risk.station}", "Zrušený spoj · ${risk.station}")
            TransferTiming.Kind.MISSED -> kt("Connection at ${risk.station} no longer fits", "Přestup se už nestihne · ${risk.station}")
            TransferTiming.Kind.TIGHT -> {
                val buffer = if (risk.bufferSeconds < 60) "< 1 min" else "${risk.bufferSeconds / 60} min"
                kt("Tight transfer at ${risk.station} · $buffer spare", "Těsný přestup · ${risk.station} · rezerva $buffer")
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.13f))
            .padding(horizontal = 9.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.WarningAmber, null, tint = color, modifier = Modifier.size(16.dp))
            Text(text, color = color, fontSize = KType.caption, fontWeight = FontWeight.SemiBold)
        }
    }
}
