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
    var sortByDelay by mutableStateOf(false)
    var expanded by mutableStateOf(emptySet<String>())

    fun reset() {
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

internal fun Group.orderedChoices(sortByDelay: Boolean, nodes: Map<String, Node>): List<String> {
    return if (!sortByDelay) choices else choices.sortedBy {
        val node = nodes[it]
        when {
            node?.unavailable == true -> Int.MAX_VALUE
            node?.delayMs == null -> Int.MAX_VALUE - 1
            else -> node.delayMs
        }
    }
}

// Only adjacent collapsed headers share corners. An expanded header is its own section.
internal fun proxyHeaderSections(groups: List<Group>, expanded: Set<String>): List<IntRange> = buildList {
    var start = 0
    groups.forEachIndexed { index, group ->
        if (group.name in expanded) {
            if (start < index) add(start until index)
            add(index..index)
            start = index + 1
        }
    }
    if (start < groups.size) add(start until groups.size)
}

@Composable
internal fun ProxyPage(
    state: Dashboard,
    browser: ProxyBrowser,
    choose: (Group, String) -> Unit,
    setMode: (RoutingMode) -> Unit,
    testAll: () -> Unit,
    testGroup: (Group) -> Unit,
    testNode: (String) -> Unit,
) {
    val groups = state.groups
    if (groups.isEmpty()) {
        EmptyState(R.drawable.ic_proxy, "暂无代理组")
        return
    }
    val sections = remember(groups, browser.expanded) { proxyHeaderSections(groups, browser.expanded) }
    val testing = state.proxyTesting
    val testEnabled = !state.busy && !testing.running
    val mode = state.routingMode ?: RoutingMode.RULE
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        ChoiceRow(
            title = "代理模式", index = 0, count = 1,
            options = RoutingMode.entries, selected = mode, label = { it.label },
            leading = { Glyph(R.drawable.ic_globe) }, showArrow = true,
            supporting = { Text("决定未命中规则的流量如何转发") },
            onSelect = setMode,
        )
        Spacer(Modifier.height(RowGap))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = testAll, enabled = testEnabled,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Glyph(R.drawable.ic_speed, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Text(if (testing.testingAll) "测速中 ${testing.completed}/${testing.total}" else "全局测速")
            }
            IconHint("全部收起") {
                FilledTonalIconButton(
                    onClick = browser::reset,
                    enabled = groups.any { it.name in browser.expanded },
                    shapes = IconButtonDefaults.shapes(),
                ) { Glyph(R.drawable.ic_collapse, "全部收起") }
            }
            IconHint("按延迟排序") {
                FilledTonalIconToggleButton(browser.sortByDelay, { browser.sortByDelay = it },
                    shapes = IconButtonDefaults.toggleableShapes()) {
                    Glyph(R.drawable.ic_sort, "按延迟排序")
                }
            }
        }
        if (testing.error != null && !testing.running) {
            Text(testing.error, Modifier.padding(start = 8.dp, top = 8.dp),
                color = if (testing.failedNodes.isEmpty()) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        LazyVerticalGrid(columns = GridCells.Adaptive(142.dp), state = browser.grid,
            contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (section in sections) {
                val count = section.last - section.first + 1
                for (index in section) {
                    val group = groups[index]
                    val open = group.name in browser.expanded
                    item(key = "group:${group.name}", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                        GroupHeader(
                            group = group, node = state.nodes[group.current], expanded = open,
                            index = index - section.first, count = count,
                            testing = group.name in testing.testingGroups,
                            enabled = testEnabled,
                            modifier = Modifier.animateItem(),
                            onClick = {
                                browser.expanded = if (open) browser.expanded - group.name
                                else browser.expanded + group.name
                            },
                            onTest = { testGroup(group) },
                        )
                    }
                    if (!open) continue
                    val choices = group.orderedChoices(browser.sortByDelay, state.nodes)
                    items(choices, key = { "node:${group.name.length}:${group.name}:$it" }, contentType = { "node" }) { name ->
                        NodeTile(
                            name = name, node = state.nodes[name], selected = name == group.current,
                            enabled = group.manual && !state.busy,
                            testing = name in testing.testingNodes,
                            failed = name in testing.failedNodes,
                            testEnabled = testEnabled,
                            modifier = Modifier.animateItem().padding(vertical = 2.dp),
                            onClick = { choose(group, name) }, onTest = { testNode(name) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(
    group: Group, node: Node?, expanded: Boolean, index: Int, count: Int,
    testing: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit, onTest: () -> Unit,
) {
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ActionIcon(
                    R.drawable.ic_speed,
                    if (testing) "正在测速 ${group.name}" else "测速 ${group.name}",
                    enabled = enabled && group.choices.isNotEmpty(), tonal = testing,
                    tint = MaterialTheme.colorScheme.primary, onClick = onTest,
                )
                if (node?.delayMs != null || node?.unavailable == true) Delay(node, false)
                Text(group.choices.size.toString(), style = MaterialTheme.typography.bodySmall)
                Glyph(R.drawable.ic_right, modifier = Modifier.rotate(angle))
            }
        },
    )
}

@Composable
private fun NodeTile(
    name: String, node: Node?, selected: Boolean, enabled: Boolean, testing: Boolean, failed: Boolean,
    testEnabled: Boolean, modifier: Modifier, onClick: () -> Unit, onTest: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val container by animateColorAsState(if (selected) colors.primary else colors.surfaceBright,
        motion.fastEffectsSpec(), label = "selection")
    val content by animateColorAsState(if (selected) colors.onPrimary else colors.onSurface,
        motion.fastEffectsSpec(), label = "selectionContent")
    val radius by animateDpAsState(if (selected) 16.dp else 12.dp, motion.fastSpatialSpec(), label = "corner")
    Surface(modifier, shape = RoundedCornerShape(radius), color = container, contentColor = content) {
        Column(Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 96.dp).padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, Modifier.weight(1f), minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (selected) Glyph(R.drawable.ic_check, "当前节点", size = 17.dp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(node?.current?.ifBlank { node.type }.orEmpty(), Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                    color = LocalContentColor.current.copy(alpha = .8f))
                Delay(node, selected, testing, failed)
                ActionIcon(
                    R.drawable.ic_speed,
                    if (testing) "正在测速 $name" else "测速 $name",
                    enabled = testEnabled, tonal = testing, tint = if (selected) colors.onPrimary else colors.primary,
                    onClick = onTest,
                )
            }
        }
    }
}

@Composable
private fun Delay(node: Node?, selected: Boolean, testing: Boolean = false, failed: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val delay = node?.delayMs
    val color = when {
        selected -> colors.onPrimary
        node?.unavailable == true || failed -> colors.error
        delay == null -> colors.onSurfaceVariant
        delay >= 800 -> colors.error
        delay >= 400 -> if (dark) Color(0xFFFFCA80) else Color(0xFF895000)
        else -> if (dark) Color(0xFF88DFAE) else Color(0xFF006D42)
    }
    Text(when {
        testing -> "测速中…"
        failed -> "失败"
        node?.unavailable == true -> "不可用"
        delay == null -> "—"
        else -> "$delay ms"
    }, color = color, style = MaterialTheme.typography.labelMedium)
}
