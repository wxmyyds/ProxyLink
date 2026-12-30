@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
private fun rowColors(): ListItemColors {
    val colors = MaterialTheme.colorScheme
    val container = colors.surfaceBright
    return ListItemDefaults.segmentedColors(
        containerColor = container, disabledContainerColor = container, selectedContainerColor = container,
        contentColor = colors.onSurface, leadingContentColor = colors.onSurfaceVariant,
        supportingContentColor = colors.onSurfaceVariant, trailingContentColor = colors.onSurfaceVariant,
        selectedContentColor = colors.onSurface, selectedLeadingContentColor = colors.onSurfaceVariant,
        selectedSupportingContentColor = colors.onSurfaceVariant,
    )
}

@Composable
internal fun SegmentedRow(
    title: String, index: Int, count: Int, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    groupTitle: Boolean = false,
) {
    SegmentedListItem(
        onClick = onClick, modifier = modifier.fillMaxWidth(), enabled = enabled,
        shapes = rowShapes(index, count), verticalAlignment = Alignment.CenterVertically,
        colors = rowColors(),
        leadingContent = leading, supportingContent = supporting, trailingContent = trailing,
    ) {
        if (groupTitle) SectionTitle(title, inset = 0.dp)
        else Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ExpandableRow(
    title: String, expanded: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier, index: Int = 0, count: Int = 1, groupTitle: Boolean = false,
    supporting: (@Composable () -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {},
) {
    val angle by animateFloatAsState(if (expanded) -90f else 90f,
        MaterialTheme.motionScheme.defaultSpatialSpec(), label = "expand")
    SegmentedRow(
        title, index, count, onClick, groupTitle = groupTitle,
        modifier = modifier.semantics { stateDescription = if (expanded) "已展开" else "已收起" },
        supporting = supporting,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                trailing()
                Glyph(R.drawable.ic_right, modifier = Modifier.rotate(angle))
            }
        },
    )
}

@Composable
internal fun SwitchRow(
    title: String, index: Int, count: Int, checked: Boolean, enabled: Boolean,
    icon: Int, summary: String, onChange: (Boolean) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    SegmentedListItem(
        checked = checked, enabled = enabled, onCheckedChange = {
            haptic.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            onChange(it)
        },
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Switch },
        shapes = rowShapes(index, count), colors = rowColors(),
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = { Glyph(icon) }, supportingContent = { Text(summary) },
        trailingContent = {
            Switch(checked, onCheckedChange = null, enabled = enabled, thumbContent = {
                Glyph(if (checked) R.drawable.ic_check else R.drawable.ic_close, size = SwitchDefaults.IconSize)
            })
        },
    ) { Text(title) }
}

@Composable
internal fun <T> ChoiceRow(
    title: String, index: Int, count: Int, options: List<T>, selected: T, label: (T) -> String,
    supporting: (@Composable () -> Unit)? = null, leading: (@Composable () -> Unit)? = null,
    onSelect: (T) -> Unit,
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
            leading = leading, supporting = supporting,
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
