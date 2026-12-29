package io.github.wxmyyds.proxylink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private typealias Links = Map<Pair<String, String>, Int>

private fun Map<Route, Int>.links(from: (Route) -> String, to: (Route) -> String): Links =
    entries.groupBy { from(it.key) to to(it.key) }.mapValues { (_, routes) -> routes.sumOf { it.value } }

private fun Map<Route, Int>.column(key: (Route) -> String) = entries.groupBy { key(it.key) }
    .map { (name, routes) -> name to routes.sumOf { it.value } }
    .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

@Composable
internal fun TopologyCard(paths: Map<Route, Int>, count: Int?) {
    OverviewCard("网络布局", R.drawable.ic_connections, count?.let { "$it 条活动连接" }) {
        if (paths.isEmpty()) {
            Hint(if (count == 0) "当前没有活动连接" else "暂无连接拓扑数据")
            return@OverviewCard
        }
        val protocols = paths.column(Route::protocol)
        val rules = paths.column(Route::rule)
        val exits = paths.column(Route::outbound)
        val colors = MaterialTheme.colorScheme
        val rowCount = maxOf(3, protocols.size, rules.size, exits.size)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Hint("传输协议")
            Hint("匹配规则")
            Hint("出站方式")
        }
        Row(Modifier.fillMaxWidth().height((rowCount * 42).dp)) {
            FlowColumn(Modifier.weight(23f), protocols, colors.tertiaryContainer, colors.onTertiaryContainer)
            FlowLinks(Modifier.weight(13f), protocols, rules, paths.links(Route::protocol, Route::rule), colors.tertiary)
            FlowColumn(Modifier.weight(28f), rules, colors.secondaryContainer, colors.onSecondaryContainer)
            FlowLinks(Modifier.weight(13f), rules, exits, paths.links(Route::rule, Route::outbound), colors.primary)
            FlowColumn(Modifier.weight(23f), exits, colors.primaryContainer, colors.onPrimaryContainer)
        }
    }
}

@Composable
private fun FlowColumn(modifier: Modifier, values: List<Pair<String, Int>>, background: Color, foreground: Color) {
    Column(modifier.fillMaxHeight()) {
        values.forEach { (name, count) ->
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Surface(Modifier.fillMaxWidth(), color = background, contentColor = foreground,
                    shape = RoundedCornerShape(11.dp)) {
                    Text("$name $count", Modifier.padding(vertical = 8.dp), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

// The curves connect the centres of the same equally spaced rows used by FlowColumn.
@Composable
private fun FlowLinks(modifier: Modifier, left: List<Pair<String, Int>>, right: List<Pair<String, Int>>,
                      edges: Links, color: Color) {
    Canvas(modifier.fillMaxHeight()) {
        val total = edges.values.sum().coerceAtLeast(1)
        for ((edge, count) in edges) {
            val from = (left.indexOfFirst { it.first == edge.first } + .5f) * size.height / left.size
            val to = (right.indexOfFirst { it.first == edge.second } + .5f) * size.height / right.size
            val path = Path().apply {
                moveTo(0f, from)
                cubicTo(size.width * .55f, from, size.width * .45f, to, size.width, to)
            }
            drawPath(path, color.copy(alpha = .42f), style = Stroke(2.dp.toPx() + 17.dp.toPx() * count / total))
        }
    }
}

@Composable
internal fun StatisticsCard(history: Map<Route, Totals>) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    OverviewCard("连接统计", R.drawable.ic_stats, "本次采样") {
        if (history.isEmpty()) {
            Hint("暂无连接统计数据")
            return@OverviewCard
        }
        val groups = remember(history, selected) {
            history.entries.groupBy { (route, _) ->
                when (selected) {
                    0 -> route.outbound
                    1 -> route.rule
                    else -> route.protocol
                }
            }.mapValues { (_, values) -> values.map { it.value }.reduce(Totals::plus) }
                .toList().sortedByDescending { it.second.down }
        }
        ConnectedOptions(listOf("出站", "规则", "协议"), selected) { selected = it }
        StatLine("分组", "连接数", "上传", "下载", label = true)
        groups.forEach { (name, totals) ->
            StatLine(name, totals.count.toString(), bytes(totals.up), bytes(totals.down))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val sum = groups.map { it.second }.reduce(Totals::plus)
        StatLine("合计", sum.count.toString(), bytes(sum.up), bytes(sum.down), label = true)
    }
}

@Composable
private fun StatLine(name: String, count: String, up: String, down: String, label: Boolean = false) {
    val style = if (label) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall
    val color = if (label) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, Modifier.weight(1f), style = style, color = color)
        Text(count, Modifier.weight(.7f), style = style, color = color, textAlign = TextAlign.End)
        Text(up, Modifier.weight(1.2f), style = style, color = color, textAlign = TextAlign.End)
        Text(down, Modifier.weight(1.2f), style = style, color = color, textAlign = TextAlign.End)
    }
}
