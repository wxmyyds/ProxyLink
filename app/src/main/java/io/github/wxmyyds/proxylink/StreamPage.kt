@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal class StreamAction(val label: String, val icon: Int, val enabled: Boolean = true,
                            val checked: Boolean? = null, val run: () -> Unit)

@Composable
private fun StreamMenu(title: String, active: Boolean, items: List<StreamAction>) {
    var open by remember(active) { mutableStateOf(false) }
    Box {
        ActionIcon(R.drawable.ic_more_vert, "更多${title}操作", enabled = active) { open = true }
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1),
                modifier = Modifier.verticalScroll(rememberScrollState())) {
                items.forEachIndexed { index, item ->
                    val shapes = MenuDefaults.itemShape(index, items.size)
                    val select = { open = false; item.run() }
                    if (item.checked == null) {
                        DropdownMenuItem(onClick = select, text = { Text(item.label) }, shape = shapes.shape,
                            leadingIcon = { Glyph(item.icon, size = 20.dp) }, enabled = item.enabled)
                    } else {
                        DropdownMenuItem(checked = item.checked, onCheckedChange = { select() },
                            text = { Text(item.label) }, shapes = shapes, enabled = item.enabled,
                            leadingIcon = { Glyph(item.icon, size = 20.dp) },
                            checkedLeadingIcon = { Glyph(R.drawable.ic_check, size = 20.dp) })
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> StreamFilter(
    choices: List<T>, selected: T, filtered: Boolean, label: (T) -> String, enabled: Boolean, choose: (T) -> Unit,
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    val angle by animateFloatAsState(if (expanded) -90f else 90f, motion.defaultSpatialSpec(), label = "filterChevron")
    val radius by animateDpAsState(if (filtered) 16.dp else 12.dp, motion.fastSpatialSpec(), label = "filterCorner")
    val container by animateColorAsState(when {
        expanded -> colors.primaryContainer
        filtered -> colors.secondaryContainer
        else -> Color.Transparent
    }, motion.fastEffectsSpec(), label = "filterSurface")
    val ink by animateColorAsState(when {
        expanded -> colors.onPrimaryContainer
        filtered -> colors.onSecondaryContainer
        else -> colors.onSurfaceVariant
    }, motion.fastEffectsSpec(), label = "filterInk")
    Box {
        // The chip shows the applied value. The popup owns the single-selection semantics.
        FilterChip(
            selected = filtered, enabled = enabled, onClick = { expanded = true },
            modifier = Modifier.testTag("stream-filter").semantics {
                role = Role.Button
                stateDescription = if (expanded) "已展开" else "已收起"
            },
            shape = RoundedCornerShape(radius.coerceAtLeast(0.dp)),
            horizontalSpacing = 4.dp, contentPadding = PaddingValues(start = 12.dp, end = 4.dp),
            colors = FilterChipDefaults.filterChipColors(containerColor = container, labelColor = ink,
                iconColor = ink, selectedContainerColor = container,
                selectedLabelColor = ink, selectedTrailingIconColor = ink),
            label = {
                AnimatedContent(label(selected), transitionSpec = {
                    (fadeIn(motion.fastEffectsSpec()) + slideInVertically(motion.fastSpatialSpec()) { it / 3 })
                        .togetherWith(fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { -it / 3 })
                        .using(SizeTransform { _, _ -> motion.fastSpatialSpec() })
                }, label = "filterValue") { value -> Text(value, maxLines = 1) }
            },
            trailingIcon = { Glyph(R.drawable.ic_right, modifier = Modifier.rotate(angle), size = FilterChipDefaults.IconSize) },
        )
        ChoiceMenu(expanded, { expanded = false }, choices, selected, label, choose)
    }
}

// Keep both menus and the optional search input outside the lazy list. Live arrivals
// must not displace the popup anchor or steal focus from the search field.
@Composable
internal fun <T> StreamPage(
    title: String, bar: TopAppBarState, active: Boolean, modifier: Modifier = Modifier, showBack: Boolean = false,
    choices: List<T>, selected: T, unfiltered: T, label: (T) -> String, choose: (T) -> Unit,
    status: String, count: Int, total: Int,
    query: String, placeholder: String, search: (String) -> Unit,
    playback: StreamAction, menu: List<StreamAction>, content: @Composable ColumnScope.() -> Unit,
) {
    var searching by remember { mutableStateOf(query.isNotEmpty()) }
    val focus = remember { FocusRequester() }
    fun closeSearch() {
        searching = false
        if (query.isNotEmpty()) search("")
    }
    BackHandler(enabled = active && searching) { closeSearch() }
    PageLayout(title, bar, 960.dp, modifier, showBack, actions = {
        ActionIcon(if (searching) R.drawable.ic_close else R.drawable.ic_search,
            if (searching) "关闭搜索" else "搜索$title", enabled = active) {
            if (searching) closeSearch() else searching = true
        }
        ActionIcon(playback.icon, playback.label, enabled = active && playback.enabled, onClick = playback.run)
        StreamMenu(title, active, menu)
    }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            if (searching) {
                SearchField(query, placeholder, Modifier.focusRequester(focus), search)
                LaunchedEffect(Unit) { if (active && query.isEmpty()) focus.requestFocus() }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StreamFilter(choices, selected, selected != unfiltered, label, active, choose)
                val amount = if (count == total) "$count 条" else "$count/$total 条"
                Text(if (status.isEmpty()) amount else "$status · $amount", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            content()
        }
    }
}

@Composable
private fun SearchField(value: String, placeholder: String, modifier: Modifier, onChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    TextField(value, onChange, modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Glyph(R.drawable.ic_search) },
        trailingIcon = if (value.isEmpty()) null else ({
            ActionIcon(R.drawable.ic_close, "清空搜索") { onChange("") }
        }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh, unfocusedContainerColor = colors.surfaceBright,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}
