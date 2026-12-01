package app.kite.ui

import app.kite.localizeLabel
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.AppSettings
import app.kite.LocalDark
import app.kite.SatelliteStyle
import app.kite.R

internal val LocalMapboxAttribution = staticCompositionLocalOf<(() -> Boolean)?> { null }

@Composable
internal fun MapboxAttribution(modifier: Modifier = Modifier, compact: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val mapbox = LocalMapboxAttribution.current
    val satellite = AppSettings.satellite
    val dark = LocalDark.current
    val bgColor = if (dark || satellite) Color.Black.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.36f)
    val logoAlpha = if (dark || satellite) 0.38f else 0.42f
    val logoFilter = if (dark || satellite) androidx.compose.ui.graphics.ColorFilter.tint(Color.White.copy(alpha = logoAlpha)) else null
    val textColor = if (dark || satellite) Color.White.copy(alpha = 0.48f) else Color(0xFF24303C).copy(alpha = 0.52f)
    Row(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .clickable(onClickLabel = "Map attribution") { if (satellite || mapbox?.invoke() != true) open = true }
            .padding(horizontal = 5.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painterResource(R.drawable.mapbox_attribution_black),
            "Mapbox",
            modifier = Modifier.height(if (compact) 12.dp else 14.dp).let { if (logoFilter == null) it.alpha(logoAlpha) else it },
            colorFilter = logoFilter,
        )
        if (satellite) {
            Text(
                AppSettings.satelliteSource.shortCredit,
                Modifier.padding(start = 4.dp),
                color = textColor,
                fontSize = if (compact) 7.5.sp else 9.sp,
                maxLines = 1,
            )
        }
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Map attribution") },
        text = {
            Column {
                if (satellite) TextButton({ context.open(AppSettings.satelliteSource.infoUrl) }) { Text(AppSettings.satelliteSource.credit) }
                TextButton({ context.open("https://www.mapbox.com/about/maps/") }) { Text("© Mapbox") }
                TextButton({ context.open("https://www.openstreetmap.org/copyright") }) { Text("© OpenStreetMap") }
                TextButton({ context.open("https://apps.mapbox.com/feedback/") }) { Text("Improve this map") }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(localizeLabel("Done")) } },
    )
}
