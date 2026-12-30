@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal class ProxyBrowser(val grid: LazyGridState) {
    var manual by mutableStateOf(true)
    var query by mutableStateOf("")
    var sortByDelay by mutableStateOf(false)
    var expanded by mutableStateOf(emptySet<String>())

    fun reset() {
        manual = true
        query = ""
        expanded = emptySet()
        grid.requestScrollToItem(0)
    }
}

@Composable
internal fun rememberProxyBrowser(): ProxyBrowser {
    val grid = rememberLazyGridState()
    return remember(grid) { ProxyBrowser(grid) }
}

private val Group.label: String get() = when (type) {
    "Selector" -> "手动选择"
    "URLTest" -> "自动选择"
    "Fallback" -> "故障转移"
    "LoadBalance" -> "负载均衡"
    else -> type
}

internal fun Group.matching(query: String, sortByDelay: Boolean, nodes: Map<String, Node>): List<String> {
    val matches = if (name.contains(query, ignoreCase = true)) choices
        else choices.filter { it.contains(query, ignoreCase = true) }
    return if (!sortByDelay) matches else matches.sortedBy {
        val node = nodes[it]
        when {
            node?.unavailable == true -> Int.MAX_VALUE
            node?.delayMs == null -> Int.MAX_VALUE - 1
            else -> node.delayMs
        }
    }
}

@Composable
internal fun ProxyPage(state: Dashboard, browser: ProxyBrowser, choose: (Group, String) -> Unit) {
    val query = browser.query.trim()
    // Searching temporarily expands matches without changing the user's normal expansion state.
    var collapsedMatches by remember(query, browser.manual) { mutableStateOf(emptySet<String>()) }
    val visible = remember(state.groups, state.nodes, browser.manual, query, browser.sortByDelay) {
        state.groups.filter { it.manual == browser.manual }.mapNotNull { group ->
            val choices = group.matching(query, browser.sortByDelay, state.nodes)
            if (choices.isEmpty() && !group.name.contains(query, true)) null else group to choices
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.weight(1f)) {
                SearchField(browser.query, "搜索代理组或节点") {
                    browser.query = it
                    browser.grid.requestScrollToItem(0)
                }
            }
            IconHint("按延迟排序") {
                FilledTonalIconToggleButton(browser.sortByDelay, { browser.sortByDelay = it },
                    shapes = IconButtonDefaults.toggleableShapes()) { Glyph(R.drawable.ic_sort, "按延迟排序") }
            }
            ActionIcon(R.drawable.ic_collapse, "全部收起", enabled = visible.any { (group, _) ->
                if (query.isEmpty()) group.name in browser.expanded else group.name !in collapsedMatches
            }) {
                if (query.isEmpty()) browser.expanded = emptySet()
                else collapsedMatches = visible.map { it.first.name }.toSet()
                browser.grid.requestScrollToItem(0)
            }
        }
        Spacer(Modifier.height(6.dp))
        ConnectedOptions(listOf("手动选择", "自动策略"), if (browser.manual) 0 else 1) {
            browser.manual = it == 0
            browser.grid.requestScrollToItem(0)
        }
        if (visible.isEmpty()) EmptyState(R.drawable.ic_search, if (query.isBlank()) "暂无此类代理组" else "没有匹配的代理组或节点")
        LazyVerticalGrid(columns = GridCells.Adaptive(142.dp), state = browser.grid,
            contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // A grid of nodes ends the current run of adjacent list rows.
            var start = 0
            visible.forEachIndexed { end, (last, choices) ->
                val expanded = if (query.isEmpty()) last.name in browser.expanded else last.name !in collapsedMatches
                if (!expanded && end != visible.lastIndex) return@forEachIndexed
                val first = start
                start = end + 1
                for (index in first..end) {
                    val group = visible[index].first
                    val open = index == end && expanded
                    item(key = "group:${group.name}", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                        GroupHeader(group, state.nodes[group.current], open, index - first, end - first + 1,
                            Modifier.animateItem()) {
                            if (query.isNotEmpty()) {
                                collapsedMatches = if (open) collapsedMatches + group.name else collapsedMatches - group.name
                            } else {
                                browser.expanded = if (open) browser.expanded - group.name else browser.expanded + group.name
                            }
                        }
                    }
                }
                val group = last
                if (expanded) {
                    items(choices, key = { "node:${group.name.length}:${group.name}:$it" }, contentType = { "node" }) { name ->
                        NodeTile(name, state.nodes[name], name == group.current, group.manual && !state.busy,
                            Modifier.animateItem().padding(vertical = 2.dp)) { choose(group, name) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(group: Group, node: Node?, expanded: Boolean, index: Int, count: Int,
                        modifier: Modifier, onClick: () -> Unit) {
    val angle by animateFloatAsState(if (expanded) -90f else 90f,
        MaterialTheme.motionScheme.defaultSpatialSpec(), label = "expand")
    SegmentedRow(
        group.name, index, count, onClick, groupTitle = true,
        modifier = modifier.semantics { stateDescription = if (expanded) "已展开" else "已收起" },
        supporting = {
            val current = group.current.ifBlank { "未选择" }
            Text("${group.label} · $current", maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (node?.delayMs != null || node?.unavailable == true) Delay(node, false)
                Text(group.choices.size.toString(), style = MaterialTheme.typography.bodySmall)
                Glyph(R.drawable.ic_right, modifier = Modifier.rotate(angle))
            }
        },
    )
}

@Composable
private fun NodeTile(name: String, node: Node?, selected: Boolean, enabled: Boolean,
                     modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val container by animateColorAsState(if (selected) colors.primary else colors.surfaceBright,
        motion.fastEffectsSpec(), label = "selection")
    val content by animateColorAsState(if (selected) colors.onPrimary else colors.onSurface,
        motion.fastEffectsSpec(), label = "selectionContent")
    val radius by animateDpAsState(if (selected) 16.dp else 12.dp, motion.fastSpatialSpec(), label = "corner")
    Surface(modifier, shape = RoundedCornerShape(radius), color = container, contentColor = content) {
        Column(Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 88.dp).padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, Modifier.weight(1f), minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (selected) Glyph(R.drawable.ic_check, "当前节点", size = 17.dp)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(node?.current?.ifBlank { node.type }.orEmpty(), Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                    color = LocalContentColor.current.copy(alpha = .8f))
                Delay(node, selected)
            }
        }
    }
}

@Composable
private fun Delay(node: Node?, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val delay = node?.delayMs
    val color = when {
        selected -> colors.onPrimary
        node?.unavailable == true -> colors.error
        delay == null -> colors.onSurfaceVariant
        delay >= 800 -> colors.error
        delay >= 400 -> if (dark) Color(0xFFFFCA80) else Color(0xFF895000)
        else -> if (dark) Color(0xFF88DFAE) else Color(0xFF006D42)
    }
    Text(when {
        node?.unavailable == true -> "不可用"
        delay == null -> "—"
        else -> "$delay ms"
    }, color = color, style = MaterialTheme.typography.labelMedium)
}
