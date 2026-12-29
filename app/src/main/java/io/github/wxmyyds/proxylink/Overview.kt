package io.github.wxmyyds.proxylink

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

internal fun bytes(value: Long?): String {
    if (value == null || value < 0) return "—"
    val units = listOf("B", "KB", "MB", "GB", "TB", "PB", "EB")
    var size = value.toDouble()
    var index = 0
    while (size >= 1024 && index < units.lastIndex) {
        size /= 1024
        index++
    }
    val number = if (index == 0 || size >= 100) String.format(Locale.ROOT, "%.0f", size)
        else String.format(Locale.ROOT, "%.1f", size)
    return "$number ${units[index]}"
}

@Composable
internal fun Overview(state: Dashboard, scroll: LazyListState, onRetry: () -> Unit) {
    val count = state.resources.lastOrNull()?.connections
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        LazyColumn(Modifier.fillMaxSize().testTag("overview"), state = scroll,
            contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item("connections") { ConnectionsCard(state, wide, onRetry) }
            if (wide) {
                item("usage-row") {
                    CardPair({ TopologyCard(state.paths, count) }, { SubscriptionCard(state.subscriptions, state.subscriptionError) })
                }
                item("stats-row") { CardPair({ StatisticsCard(state.history) }, { NetworkCard(state.network) }) }
            } else {
                item("topology") { TopologyCard(state.paths, count) }
                item("usage") { SubscriptionCard(state.subscriptions, state.subscriptionError) }
                item("stats") { StatisticsCard(state.history) }
                item("network") { NetworkCard(state.network) }
            }
        }
    }
}

@Composable
private fun CardPair(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) { first() }
        Box(Modifier.weight(1f)) { second() }
    }
}

@Composable
internal fun OverviewCard(title: String, icon: Int, detail: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Glyph(icon, color = colors.primary, size = 20.dp)
                SectionTitle(title, Modifier.weight(1f))
                if (detail != null) Hint(detail)
            }
            content()
        }
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ConnectionsCard(state: Dashboard, wide: Boolean, onRetry: () -> Unit) {
    val latest = state.traffic.lastOrNull()
    val gauge = state.resources.lastOrNull()
    val status = when {
        state.trafficError != null -> "流量已中断"
        latest == null -> "等待流量数据"
        else -> "实时流量"
    }
    OverviewCard("连接", R.drawable.ic_activity, status) {
        val rates: @Composable RowScope.() -> Unit = {
            RateCard(Modifier.weight(1f), false, state.traffic.map { it.up }, latest?.upTotal)
            RateCard(Modifier.weight(1f), true, state.traffic.map { it.down }, latest?.downTotal)
        }
        val gauges: @Composable RowScope.() -> Unit = {
            Gauge(Modifier.weight(1f), R.drawable.ic_connections, "活动连接", gauge?.connections?.toString() ?: "—",
                state.resources.map { it.connections.toLong() })
            Gauge(Modifier.weight(1f), R.drawable.ic_chip, "内存占用", bytes(gauge?.memory),
                state.resources.takeLastWhile { it.memory != null }.mapNotNull { it.memory })
        }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { rates(); gauges() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = rates)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = gauges)
        }
        val error = state.trafficError ?: state.resourcesError
        if (error != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text("重连") }
        }
    }
}

@Composable
private fun Gauge(modifier: Modifier, icon: Int, label: String, value: String, samples: List<Long>) {
    Surface(modifier, shape = RoundedCornerShape(21.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Glyph(icon, size = 17.dp)
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
            Text(value, style = MaterialTheme.typography.headlineSmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Light)
            Sparkline(samples, MaterialTheme.colorScheme.primary, 12, 10L)
        }
    }
}

@Composable
private fun RateCard(modifier: Modifier, download: Boolean, samples: List<Long>, total: Long?) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = RoundedCornerShape(21.dp),
        color = if (download) colors.primaryContainer else colors.tertiaryContainer) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(if (download) R.drawable.ic_down else R.drawable.ic_up, size = 17.dp)
                Spacer(Modifier.width(4.dp))
                Text(if (download) "下载" else "上传", style = MaterialTheme.typography.labelLarge)
            }
            val rate = samples.lastOrNull()
            val display = bytes(rate)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(display.substringBefore(' '), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Light, modifier = Modifier.alignByBaseline())
                if (rate != null) Text(" ${display.substringAfter(' ')}/s", Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            Sparkline(samples, LocalContentColor.current, 60, 60000L)
            Text("累计 ${bytes(total)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Sparkline(samples: List<Long>, color: Color, intervals: Int, floor: Long) {
    val progress = remember { Animatable(1f) }
    LaunchedEffect(samples) {
        if (samples.size > intervals) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(900, easing = LinearEasing))
        }
    }
    Canvas(Modifier.fillMaxWidth().height(40.dp).clipToBounds().padding(vertical = 3.dp)) {
        if (samples.size < 2) return@Canvas
        val ceiling = samples.max().coerceAtLeast(floor) * 1.05f
        // Fill the card as data arrives; never draw a fictitious zero-valued history.
        val window = minOf(samples.lastIndex, intervals)
        val step = size.width / window
        val start = if (window < intervals) 0f else (1f - progress.value) * step
        val line = Path()
        var previous = 0f
        samples.forEachIndexed { i, sample ->
            val x = start + step * i
            val y = size.height * (1 - sample / ceiling)
            if (i == 0) line.moveTo(x, y)
            else line.cubicTo(x - step / 2, previous, x - step / 2, y, x, y)
            previous = y
        }
        drawPath(line, color, style = Stroke(1.6.dp.toPx()))
        line.lineTo(start + samples.lastIndex * step, size.height)
        line.lineTo(start, size.height)
        line.close()
        drawPath(line, Brush.verticalGradient(listOf(color.copy(alpha = .24f), Color.Transparent)))
    }
}
