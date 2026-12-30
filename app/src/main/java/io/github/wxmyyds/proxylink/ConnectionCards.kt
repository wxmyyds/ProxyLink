package io.github.wxmyyds.proxylink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlin.math.log10

// zashboard topology.ts: keys include the layer. Direct paths bypass the entry column.
internal data class Vertex(val layer: Int, val label: String)
internal data class Link(val from: Vertex, val to: Vertex, val count: Int) {
    val weight = 10f * log10(count + 1f)
}

private fun Route.vertices() = buildList {
    add(Vertex(0, source.ifEmpty { "-" }))
    add(Vertex(1, rule.ifEmpty { "-" }))
    if (entry != exit) add(Vertex(2, entry))
    add(Vertex(3, exit))
}

internal fun topology(paths: Map<Route, Int>): List<Link> {
    val counts = mutableMapOf<Pair<Vertex, Vertex>, Int>()
    for ((route, count) in paths) {
        if (route.exit.isEmpty()) continue
        for (edge in route.vertices().zipWithNext()) counts[edge] = (counts[edge] ?: 0) + count
    }
    return counts.map { (edge, count) -> Link(edge.first, edge.second, count) }
}

private val layers = listOf("来源 IP", "匹配规则", "链路入口", "链路出口")

@Composable
internal fun TopologyCard(paths: Map<Route, Int>, count: Int?) {
    var frozen by remember { mutableStateOf<Map<Route, Int>?>(null) }
    var selected by remember { mutableStateOf<Vertex?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val frame = frozen ?: paths
    val filtered = remember(frame, query) {
        if (query.isBlank()) frame else frame.filterKeys { route ->
            route.vertices().any { it.label.contains(query.trim(), ignoreCase = true) }
        }
    }
    val links = remember(filtered) { topology(filtered) }
    val focus = selected
    val highlighted = remember(filtered, focus) {
        if (focus == null) emptyList() else topology(filtered.filterKeys { focus in it.vertices() })
    }
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = filtering, onClick = {
                filtering = !filtering
                query = ""
                selected = null
                frozen = null
            }, label = { Text("筛选") })
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                frozen = if (frozen == null) paths else null
                selected = null
            }) { Text(if (frozen == null) "暂停" else "继续") }
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "全屏") }
        }
        if (filtering) SearchField(query, "来源、规则、策略组或节点") { query = it; selected = null }
        if (links.isEmpty()) {
            Hint(when {
                count == null -> "暂无连接数据"
                count == 0 -> "当前没有活动连接"
                query.isNotBlank() -> "没有匹配的连接"
                else -> "暂无可用的代理链"
            })
        } else {
            val detail = focus?.let { vertex ->
                val matches = filtered.filterKeys { vertex in it.vertices() }.values.sum()
                "${layers[vertex.layer]} · ${vertex.label} · $matches 条连接"
            }
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (edge in highlighted.filter { it.from == focus || it.to == focus }) {
                        Hint("${edge.from.label} → ${edge.to.label} · ${edge.count}")
                    }
                }
            }
            Sankey(links, highlighted, expanded) { vertex ->
                if (selected == vertex) {
                    selected = null
                    frozen = null
                } else {
                    frozen = frame
                    selected = vertex
                }
            }
        }
    }
    OverviewCard("网络布局", R.drawable.ic_connections, "${filtered.values.sum()} 条连接".takeIf { count != null }) {
        if (!expanded) content() else Hint("正在全屏查看")
    }
    if (expanded) Dialog(onDismissRequest = { expanded = false }, properties = DialogProperties(
        usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceBright) {
            Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("网络布局")
                content()
            }
        }
    }
}

private data class Lane(val top: Float, val height: Float, val unit: Float)

// Stack each incoming/outgoing band separately. Log weights compress large connection counts;
// the numbers shown on inspection are the original counts, never the scaled widths.
@Composable
private fun Sankey(links: List<Link>, highlighted: List<Link>, expanded: Boolean, select: (Vertex) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tints = listOf(colors.primary, colors.tertiary, colors.secondary, colors.error)
    val columns = remember(links) {
        (links.map { it.from } + links.map { it.to }).distinct().sortedBy { it.label }.groupBy { it.layer }
    }
    val active = remember(highlighted) { highlighted.map { it.from to it.to }.toSet() }
    val lanes = remember(columns, links, expanded) {
        val incoming = links.groupBy { it.to }
        val outgoing = links.groupBy { it.from }
        val weights = columns.values.flatten().associateWith { vertex ->
            maxOf(incoming[vertex].orEmpty().sumOf { it.weight.toDouble() },
                outgoing[vertex].orEmpty().sumOf { it.weight.toDouble() }).toFloat()
        }
        val height = maxOf(if (expanded) 420f else 245f, columns.values.maxOf { it.size } * 50f)
        val positions = mutableMapOf<Vertex, Lane>()
        for (nodes in columns.values) {
            val scale = (height - nodes.size * 40f) / nodes.sumOf { weights.getValue(it).toDouble() }.toFloat()
            var y = 0f
            for (node in nodes) {
                val size = 24f + weights.getValue(node) * scale
                positions[node] = Lane(y + 8f, size, size / weights.getValue(node))
                y += size + 16f
            }
        }
        height to positions
    }
    val (height, positions) = lanes
    // A wide scrollable surface makes long node labels legible on portrait phones.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewport = if (expanded && maxWidth < 720.dp) Modifier.horizontalScroll(rememberScrollState()).width(720.dp)
            else Modifier.fillMaxWidth()
        Column(viewport) {
            GraphLayers(links, active, positions, height, expanded, tints, select)
        }
    }
}

@Composable
private fun GraphLayers(links: List<Link>, active: Set<Pair<Vertex, Vertex>>, positions: Map<Vertex, Lane>,
                        height: Float, expanded: Boolean, tints: List<androidx.compose.ui.graphics.Color>,
                        select: (Vertex) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth()) {
        layers.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = if (expanded) 1600.dp else 330.dp)
        .verticalScroll(rememberScrollState())) {
        val cell = maxWidth / 4
        Box(Modifier.fillMaxWidth().height(height.dp)) {
            Canvas(Modifier.matchParentSize()) {
                val starts = mutableMapOf<Vertex, Float>()
                val ends = mutableMapOf<Vertex, Float>()
                fun x(layer: Int) = if (layer == 3) size.width - 3.dp.toPx() else cell.toPx() * layer + 3.dp.toPx()
                for (edge in links) {
                    val a = positions.getValue(edge.from)
                    val b = positions.getValue(edge.to)
                    val left = x(edge.from.layer)
                    val right = x(edge.to.layer)
                    val mid = (left + right) / 2f
                    val start = starts[edge.from] ?: a.top
                    val end = ends[edge.to] ?: b.top
                    val bottomLeft = start + edge.weight * a.unit
                    val bottomRight = end + edge.weight * b.unit
                    starts[edge.from] = bottomLeft
                    ends[edge.to] = bottomRight
                    val path = Path().apply {
                        moveTo(left, start.dp.toPx())
                        cubicTo(mid, start.dp.toPx(), mid, end.dp.toPx(), right, end.dp.toPx())
                        lineTo(right, bottomRight.dp.toPx())
                        cubicTo(mid, bottomRight.dp.toPx(), mid, bottomLeft.dp.toPx(), left, bottomLeft.dp.toPx())
                        close()
                    }
                    val opacity = when {
                        active.isEmpty() -> .24f
                        (edge.from to edge.to) in active -> .48f
                        else -> .045f
                    }
                    drawPath(path, Brush.horizontalGradient(listOf(tints[edge.from.layer], tints[edge.to.layer]),
                        startX = left, endX = right), alpha = opacity)
                }
                positions.forEach { (node, lane) ->
                    drawRect(tints[node.layer], androidx.compose.ui.geometry.Offset(x(node.layer) - 3.dp.toPx(), lane.top.dp.toPx()),
                        androidx.compose.ui.geometry.Size(6.dp.toPx(), lane.height.dp.toPx()))
                }
            }
            for ((node, lane) in positions) {
                Box(Modifier.offset(cell * node.layer, (lane.top + lane.height / 2 - 20f).dp)
                    .width(cell).height(40.dp).clickable { select(node) }
                    .padding(start = if (node.layer == 3) 2.dp else 8.dp, end = if (node.layer == 3) 8.dp else 2.dp),
                    contentAlignment = if (node.layer == 3) Alignment.CenterEnd else Alignment.CenterStart) {
                    Surface(color = colors.surfaceBright.copy(alpha = .87f), shape = RoundedCornerShape(5.dp)) {
                        Text(node.label, Modifier.padding(horizontal = 2.dp), style = MaterialTheme.typography.labelSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
