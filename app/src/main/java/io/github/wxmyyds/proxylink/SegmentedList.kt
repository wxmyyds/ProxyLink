@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round

// ColdFront's segmented list treatment. Static content shares the outline, not a fake click.
internal val RowGap = ListItemDefaults.SegmentedGap

@Composable
internal fun rowShapes(index: Int, count: Int): ListItemShapes {
    if (count > 1) return ListItemDefaults.segmentedShapes(index, count)
    val corner = MaterialTheme.shapes.large
    return ListItemDefaults.shapes(shape = corner, selectedShape = corner, pressedShape = corner,
        focusedShape = corner, hoveredShape = corner)
}

@Composable
internal fun SegmentedRow(
    title: String, index: Int, count: Int, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
    container: Color = MaterialTheme.colorScheme.surfaceBright,
    leading: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    SegmentedListItem(
        onClick = onClick, modifier = modifier.fillMaxWidth(), enabled = enabled,
        shapes = rowShapes(index, count), verticalAlignment = Alignment.CenterVertically,
        colors = ListItemDefaults.segmentedColors(
            containerColor = container, disabledContainerColor = container,
            contentColor = colors.onSurface, leadingContentColor = colors.onSurfaceVariant,
            supportingContentColor = colors.onSurfaceVariant, trailingContentColor = colors.onSurfaceVariant,
        ),
        leadingContent = leading, supportingContent = supporting, trailingContent = trailing,
    ) { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

@Composable
internal fun <T> ChoiceRow(
    title: String, index: Int, count: Int, options: List<T>, selected: T, label: (T) -> String,
    supporting: (@Composable () -> Unit)? = null, onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<IntOffset?>(null) }
    val haptic = LocalHapticFeedback.current
    Box {
        SegmentedRow(
            title, index, count, onClick = { expanded = true },
            // Observe the press without consuming it. Only the native row click opens the menu.
            modifier = Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    anchor = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.round()
                }
            }.onPreviewKeyEvent { anchor = null; false },
            container = MaterialTheme.colorScheme.surfaceContainer,
            supporting = supporting,
            trailing = {
                Text(label(selected), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
        )
        val position = anchor
        val origin = if (position == null) Modifier.align(Alignment.BottomStart)
            else Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { position }
        Box(origin.size(0.dp)) {
            DropdownMenuPopup(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1),
                    modifier = Modifier.verticalScroll(rememberScrollState())) {
                    options.forEachIndexed { i, item ->
                        DropdownMenuItem(
                            selected = item == selected,
                            onClick = {
                                expanded = false
                                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                                if (item != selected) onSelect(item)
                            },
                            text = { Text(label(item)) }, shapes = MenuDefaults.itemShape(i, options.size),
                            checkedLeadingIcon = { Glyph(R.drawable.ic_check, size = 20.dp) },
                        )
                    }
                }
            }
        }
    }
}
