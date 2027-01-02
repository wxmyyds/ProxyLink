@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
internal fun rowColors(): ListItemColors {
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

// Material keys its internal shape animator by the complete ListItemShapes. A section change
// would reset that animator on release. Keep one pair of springs per keyed group instead.
internal data class HeaderCorners(val top: Dp, val bottom: Dp) : Shape by RoundedCornerShape(top, top, bottom, bottom)

@Composable
internal fun animatedHeaderShapes(
    index: Int, count: Int, pressed: Boolean, focused: Boolean = false, hovered: Boolean = false,
): ListItemShapes {
    val base = rowShapes(index, count)
    val target = when {
        pressed -> base.pressedShape
        focused -> base.focusedShape
        hovered -> base.hoveredShape
        else -> base.shape
    } as? CornerBasedShape ?: return base
    val density = LocalDensity.current
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val top by animateDpAsState(with(density) { target.topStart.toPx(Size.Zero, density).toDp() },
        spec, label = "headerTop")
    val bottom by animateDpAsState(with(density) { target.bottomStart.toPx(Size.Zero, density).toDp() },
        spec, label = "headerBottom")
    val outline = HeaderCorners(top.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp))
    return ListItemShapes(outline, outline, outline, outline, outline, outline)
}

@Composable
internal fun SegmentedRow(
    title: String, index: Int, count: Int, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    groupTitle: (@Composable (String) -> Unit)? = null,
) {
    val source = if (groupTitle != null) remember { MutableInteractionSource() } else null
    val shapes = if (source == null) rowShapes(index, count) else animatedHeaderShapes(index, count,
        source.collectIsPressedAsState().value, source.collectIsFocusedAsState().value,
        source.collectIsHoveredAsState().value)
    SegmentedListItem(
        onClick = onClick, modifier = modifier.fillMaxWidth(), enabled = enabled,
        interactionSource = source, shapes = shapes, verticalAlignment = Alignment.CenterVertically,
        colors = rowColors(),
        leadingContent = leading, supportingContent = supporting, trailingContent = trailing,
    ) {
        if (groupTitle != null) groupTitle(title)
        else Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// Only adjacent collapsed headers share corners. An expanded header is its own section.
internal fun groupHeaderSections(groups: List<String>, expanded: Set<String>): List<IntRange> = buildList {
    var start = 0
    groups.forEachIndexed { index, group ->
        if (group in expanded) {
            if (start < index) add(start until index)
            add(index..index)
            start = index + 1
        }
    }
    if (start < groups.size) add(start until groups.size)
}

@Composable
internal fun ExpandableGroupHeader(
    name: String, countLabel: String, summary: String, expanded: Boolean,
    index: Int, count: Int, modifier: Modifier, onClick: () -> Unit,
    action: (@Composable () -> Unit)? = null,
) {
    val angle by animateFloatAsState(if (expanded) -90f else 90f,
        MaterialTheme.motionScheme.defaultSpatialSpec(), label = "expand")
    SegmentedRow(
        name, index, count, onClick,
        groupTitle = { title ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionTitle(title, Modifier.weight(1f, fill = false).alignByBaseline(), inset = 0.dp)
                Text(countLabel, Modifier.alignByBaseline(), maxLines = 1,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        modifier = modifier.semantics { stateDescription = if (expanded) "已展开" else "已收起" },
        supporting = { Text(summary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                action?.invoke()
                Glyph(R.drawable.ic_right, modifier = Modifier.rotate(angle))
            }
        },
    )
}

@Composable
internal fun switchRowShapes(index: Int, count: Int): ListItemShapes {
    val base = rowShapes(index, count)
    // SegmentedListItem maps checked to selected. Only a press should change the outline.
    return base.copy(selectedShape = base.shape, focusedShape = base.shape,
        hoveredShape = base.shape, draggedShape = base.shape)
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
        shapes = switchRowShapes(index, count), colors = rowColors(),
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
    valueStyle: TextStyle = MaterialTheme.typography.bodySmall, enabled: Boolean = true, onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf(options) }
    var anchor by remember { mutableStateOf<IntOffset?>(null) }
    Box {
        SegmentedRow(
            title, index, count, enabled = enabled, onClick = { choices = options; expanded = true },
            // Observe the press without consuming it. Only the native row click opens the menu.
            modifier = Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    anchor = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.round()
                }
            }.onPreviewKeyEvent { anchor = null; false },
            leading = leading, supporting = supporting,
            trailing = {
                Text(label(selected), style = valueStyle, color = MaterialTheme.colorScheme.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
        )
        val position = anchor
        val origin = if (position == null) Modifier.align(Alignment.BottomStart)
            else Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { position }
        Box(origin.size(0.dp)) {
            // A refreshed connection snapshot must not move an option under a finger.
            ChoiceMenu(expanded && enabled, { expanded = false }, choices, selected, label, onSelect)
        }
    }
}

@Composable
internal fun <T> ChoiceMenu(
    expanded: Boolean, dismiss: () -> Unit, options: List<T>, selected: T, label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    DropdownMenuPopup(expanded = expanded, onDismissRequest = dismiss) {
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1),
            modifier = Modifier.verticalScroll(rememberScrollState())) {
            options.forEachIndexed { i, item ->
                DropdownMenuItem(
                    selected = item == selected,
                    onClick = {
                        dismiss()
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
