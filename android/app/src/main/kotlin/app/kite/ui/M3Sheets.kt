@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.KType
import app.kite.interfaceSheet
import app.kite.interfaceSurface
import app.kite.localizeLabel
import app.kite.primaryText
import app.kite.secondaryText

/** Something to pick from a sheet: an icon, its name, and what it does. */
internal class KiteAction(
    val icon: ImageVector,
    val label: String,
    val color: Long = 0x2563EB,
    val destructive: Boolean = false,
    val run: () -> Unit,
)

private val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/** The colour an action's icon sits on, as the "Add to Saved" sheet draws its rows. */
@Composable
private fun ActionRow(icon: ImageVector, color: Long, label: String, destructive: Boolean, pick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            pick()
        },
        shape = RoundedCornerShape(20.dp),
        color = interfaceSurface,
        border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            M3IconBadge(icon, if (destructive) 0xDC2626 else color, size = 38.dp, iconSize = 19.dp)
            Text(
                label, Modifier.weight(1f), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold,
                color = if (destructive) MaterialTheme.colorScheme.error else primaryText,
            )
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * A list of choices in a bottom sheet, in place of the old pop-up menus: one row per choice,
 * each with its icon, in the app's own colours. A choice closes the sheet and then runs.
 */
@Composable
internal fun KiteActionSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    subtitle: String? = null,
    actions: List<KiteAction>,
    above: (@Composable () -> Unit)? = null,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = interfaceSheet, shape = SheetShape) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (title != null) Text(
                title, fontSize = KType.title3, fontWeight = FontWeight.Bold, color = primaryText,
                modifier = Modifier.padding(bottom = if (subtitle == null) 4.dp else 0.dp),
            )
            if (subtitle != null) Text(
                subtitle, fontSize = KType.footnote, color = secondaryText, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp),
            )
            above?.invoke()
            for (action in actions) ActionRow(action.icon, action.color, action.label, action.destructive) {
                onDismiss()
                action.run()
            }
        }
    }
}

/**
 * A question with two answers. The name of the button says what it does; a destructive one is
 * red. The count in [message] is what tells the user how much "Delete" would remove.
 */
@Composable
internal fun KiteConfirmDialog(
    title: String,
    message: String?,
    confirmLabel: String,
    destructive: Boolean,
    icon: ImageVector,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = interfaceSurface,
        shape = RoundedCornerShape(28.dp),
        icon = { M3IconBadge(icon, if (destructive) 0xDC2626 else 0x2563EB, size = 44.dp, iconSize = 22.dp) },
        title = { Text(title, fontWeight = FontWeight.Bold, color = primaryText) },
        text = message?.let { { Text(it, color = secondaryText, fontSize = KType.subheadline) } },
        confirmButton = {
            val error = MaterialTheme.colorScheme.error
            val onError = MaterialTheme.colorScheme.onError
            Button(
                onClick = { onDismiss(); onConfirm() },
                shape = CircleShape,
                colors = if (destructive) ButtonDefaults.buttonColors(containerColor = error, contentColor = onError)
                else ButtonDefaults.buttonColors(),
            ) { Text(confirmLabel, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onDismiss) { Text(localizeLabel("Cancel")) } },
    )
}

/** The rows of a [KiteMenuSheet], written one under another as a pop-up menu's items were. */
internal class KiteMenuBuilder {
    internal val rows = mutableListOf<KiteAction>()
    fun item(icon: ImageVector, label: String, destructive: Boolean = false, color: Long = 0x2563EB, onClick: () -> Unit) {
        rows += KiteAction(icon, label, color, destructive, onClick)
    }
}

/**
 * A sheet of choices written the way the old pop-up menus were, so a menu could become a sheet
 * row for row: same icons, same names, same order.
 */
@Composable
internal fun KiteMenuSheet(onDismiss: () -> Unit, title: String? = null, subtitle: String? = null, build: KiteMenuBuilder.() -> Unit) {
    val actions = KiteMenuBuilder().apply(build).rows
    KiteActionSheet(onDismiss = onDismiss, title = title, subtitle = subtitle, actions = actions)
}

/** A moment to choose: where the choice starts and where it ends up. */
internal class DateTimeRequest(val initial: Long, val onPicked: (Long) -> Unit)

/**
 * Day first, then the time: the two M3 sheets above in turn, in place of the system's old date
 * and time dialogs. The second opens once the first has gone.
 */
@Composable
internal fun KiteDateTimePicker(request: DateTimeRequest?, onDismiss: () -> Unit) {
    if (request == null) return
    val zone = remember(request) { java.time.ZoneId.systemDefault() }
    val initial = remember(request) { java.time.Instant.ofEpochMilli(request.initial).atZone(zone) }
    var day by remember(request) { mutableStateOf<java.time.LocalDate?>(null) }
    var stage by remember(request) { mutableIntStateOf(0) }
    when (stage) {
        0 -> KiteDateSheet(initial = initial.toLocalDate(), onDismiss = onDismiss, onPick = { day = it; stage = 1 })
        1 -> LaunchedEffect(Unit) { kotlinx.coroutines.delay(280); stage = 2 }
        2 -> KiteTimeSheet(
            initialMinuteOfDay = initial.hour * 60 + initial.minute,
            onDismiss = onDismiss,
        ) { hour, minute ->
            val time = day?.atTime(hour, minute)?.atZone(zone)?.withSecond(0)?.withNano(0) ?: initial
            request.onPicked(time.toInstant().toEpochMilli())
        }
    }
}

/** A name to type, with the answer given back as typed. An empty name is not accepted. */
@Composable
internal fun KiteTextDialog(
    title: String,
    initial: String,
    label: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    fun done() {
        val value = text.trim()
        if (value.isEmpty()) return
        onDismiss()
        onConfirm(value)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = interfaceSurface,
        shape = RoundedCornerShape(28.dp),
        title = { Text(title, fontWeight = FontWeight.Bold, color = primaryText) },
        text = {
            OutlinedTextField(
                text, { text = it }, singleLine = true,
                label = { Text(label) },
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { done() }),
            )
        },
        confirmButton = { Button({ done() }, enabled = text.isNotBlank(), shape = CircleShape) { Text(confirmLabel, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onDismiss) { Text(localizeLabel("Cancel")) } },
    )
}

/**
 * A list of switches in a bottom sheet, for choosing several things at once (which lists a place
 * is in). Each row can be tapped or its box ticked; extra choices sit above the rows.
 */
@Composable
internal fun KiteCheckSheet(
    onDismiss: () -> Unit,
    title: String,
    subtitle: String?,
    options: List<Pair<String, Boolean>>,
    onToggle: (Int) -> Unit,
    extra: List<KiteAction> = emptyList(),
    doneLabel: String = localizeLabel("Done"),
) {
    val haptic = LocalHapticFeedback.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = interfaceSheet, shape = SheetShape) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, fontSize = KType.title3, fontWeight = FontWeight.Bold, color = primaryText)
            if (subtitle != null) Text(
                subtitle, fontSize = KType.footnote, color = secondaryText, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp),
            )
            for (action in extra) ActionRow(action.icon, action.color, action.label, action.destructive) {
                onDismiss()
                action.run()
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                options.forEachIndexed { index, (name, on) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggle(index)
                            })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Checkbox(on, onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggle(index)
                        })
                        Text(name, Modifier.weight(1f), fontSize = 15.5.sp, color = primaryText)
                    }
                }
            }
            Button(onDismiss, Modifier.fillMaxWidth(), shape = CircleShape) { Text(doneLabel, fontWeight = FontWeight.Bold) }
        }
    }
}
