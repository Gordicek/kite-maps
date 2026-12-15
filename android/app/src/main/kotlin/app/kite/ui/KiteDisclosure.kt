package app.kite.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.kite.*

internal val sectionCurve = CubicBezierEasing(.18f, .85f, .22f, 1f)

@Composable
internal fun SectionReveal(open: Boolean, content: @Composable () -> Unit) {
    val reduce = AppSettings.reducedMotion
    AnimatedVisibility(open,
        enter = if (reduce) EnterTransition.None else expandVertically(tween(185, easing = sectionCurve), expandFrom = Alignment.Top) + fadeIn(tween(92)),
        exit = if (reduce) ExitTransition.None else shrinkVertically(tween(200, easing = sectionCurve), shrinkTowards = Alignment.Top) + fadeOut(tween(65))
    ) { content() }
}

@Composable
internal fun SectionArrow(open: Boolean, description: String? = null) {
    val rotation by animateFloatAsState(if (open) 90f else 0f, tween(if (AppSettings.reducedMotion) 0 else 155, easing = sectionCurve), label = "Chevron")
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, description, Modifier.rotate(rotation).size(20.dp), tint = interfaceAccentText)
}

@Composable
internal fun KiteDisclosure(
    title: String, icon: ImageVector = Icons.Filled.Tune, initiallyOpen: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    M3AccordionGroup(title, title, icon, 0x587CB7, defaultExpanded = initiallyOpen, content = content)
}
