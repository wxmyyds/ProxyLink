@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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

// Keep both menus and the optional search input outside the lazy list. Live arrivals
// must not displace the popup anchor or steal focus from the search field.
@Composable
internal fun <T> StreamPage(
    title: String, bar: TopAppBarState, active: Boolean, modifier: Modifier = Modifier, showBack: Boolean = false,
    choices: List<T>, selected: T, label: (T) -> String, choose: (T) -> Unit,
    status: String, count: Int, total: Int,
    query: String, placeholder: String, search: (String) -> Unit,
    playback: StreamAction, menu: List<StreamAction>, content: @Composable ColumnScope.() -> Unit,
) {
    var choosing by remember(active) { mutableStateOf(false) }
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
                Box {
                    FilledTonalButton(onClick = { choosing = true }, enabled = active,
                        modifier = Modifier.testTag("stream-filter"), shapes = ButtonDefaults.shapes(),
                        contentPadding = PaddingValues(start = 16.dp, end = 10.dp)) {
                        Text(label(selected))
                        Spacer(Modifier.width(4.dp))
                        Glyph(R.drawable.ic_right, modifier = Modifier.rotate(if (choosing) -90f else 90f), size = 18.dp)
                    }
                    ChoiceMenu(choosing, { choosing = false }, choices, selected, label, choose)
                }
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
