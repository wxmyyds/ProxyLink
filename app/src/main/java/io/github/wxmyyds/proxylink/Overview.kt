package io.github.wxmyyds.proxylink

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.roundToInt

internal fun bytes(value: Long?, binary: Boolean = false): String {
    if (value == null || value < 0) return "—"
    val units = if (binary) listOf("B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
        else listOf("B", "kB", "MB", "GB", "TB", "PB", "EB")
    val scale = if (binary) 1024 else 1000
    var size = value.toDouble()
    var index = 0
    while (size >= scale && index < units.lastIndex) {
        size /= scale
        index++
    }
    val number = BigDecimal.valueOf(size).round(MathContext(3, RoundingMode.HALF_UP)).stripTrailingZeros()
    return "${number.toPlainString()} ${units[index]}"
}

@Composable
internal fun Overview(state: Dashboard, scroll: LazyListState, actions: DashboardActions) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val usable = (maxWidth - 32.dp) / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val wide = usable >= 680.dp
        var sort by rememberSaveable { mutableStateOf(HistorySort.DOWNLOAD) }
        var descending by rememberSaveable { mutableStateOf(true) }
        val history = state.history
        val rows by rememberRankedRows(history, sort, descending)
        LazyColumn(Modifier.fillMaxSize().testTag("overview"), state = scroll,
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap)) {
            item("connections") {
                LiveTraffic(state, wide, stackRates = usable < 296.dp) { actions.observe(Feed.OVERVIEW) }
            }
            item("network") {
                Box(Modifier.padding(vertical = 16.dp - RowGap)) { NetworkCard(state.network, wide, actions::network) }
            }
            item("stats") {
                StatisticsHeader(history, state.historyError, actions::clearHistory, sort, descending) { field ->
                    descending = if (field == sort) !descending else field != HistorySort.NAME
                    sort = field
                }
            }
            // Keep the visible rank stable as live counters change, not the name currently at it.
            items(history.rows.size, contentType = { "statistic" }) { index ->
                StatisticsDetail(index, history.rows.size, rows[index], compact = usable < 328.dp)
            }
        }
    }
}

@Composable
internal fun OverviewSection(
    title: String, trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(title, Modifier.weight(1f))
            if (trailing != null) Box(Modifier.padding(bottom = 8.dp)) { trailing() }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun LiveTraffic(state: Dashboard, wide: Boolean, stackRates: Boolean, onRetry: () -> Unit) {
    val latest = state.traffic.lastOrNull()
    val gauge = state.resources.lastOrNull()
    val status = when {
        state.trafficError != null -> "流量已中断"
        latest == null -> "等待流量数据"
        else -> "近 60 秒"
    }
    OverviewSection("实时流量", trailing = { Box(Modifier.padding(end = 8.dp)) { Hint(status) } }) {
        val rates: @Composable (Modifier) -> Unit = { modifier ->
            RateCard(modifier, true, state.traffic.map { it.down }, latest?.downTotal ?: gauge?.download)
            RateCard(modifier, false, state.traffic.map { it.up }, latest?.upTotal ?: gauge?.upload)
        }
        if (stackRates) rates(Modifier.fillMaxWidth()) else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rates(Modifier.weight(1f))
                if (wide) ConnectionSummary(Modifier.weight(1f), state, vertical = true)
            }
        }
        if (!wide) ConnectionSummary(Modifier.fillMaxWidth(), state, vertical = stackRates)
        val error = state.trafficError ?: state.resourcesError ?: state.memoryError
        if (error != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text("重连") }
        }
    }
}

@Composable
private fun ConnectionSummary(modifier: Modifier, state: Dashboard, vertical: Boolean) {
    val count = state.resources.lastOrNull()?.connections?.toString() ?: "—"
    val memory = bytes(state.memory, true)
    val samples = state.resources.map { it.connections.toLong() }
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceBright) {
        val padding = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        if (vertical) {
            Column(padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("活动连接", style = MaterialTheme.typography.labelLarge)
                Text(count, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
                Sparkline(Modifier.fillMaxWidth(), samples, colors.primary, rate = false)
                Hint("内存占用 $memory")
            }
        } else {
            Row(padding, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column {
                    Hint("活动连接")
                    Text(count, style = MaterialTheme.typography.titleMedium)
                }
                Sparkline(Modifier.weight(1f), samples, colors.primary, rate = false)
                Column(horizontalAlignment = Alignment.End) {
                    Hint("内存占用")
                    Text(memory, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun RateCard(modifier: Modifier, download: Boolean, samples: List<Long>, total: Long?) {
    val colors = MaterialTheme.colorScheme
    val accent = if (download) colors.primary else colors.tertiary
    Surface(modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceBright) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(if (download) R.drawable.ic_down else R.drawable.ic_up, size = 18.dp, color = accent)
                Spacer(Modifier.width(4.dp))
                Text(if (download) "下载" else "上传", style = MaterialTheme.typography.labelLarge)
            }
            val rate = samples.lastOrNull()
            val display = bytes(rate)
            Row {
                Text(display.substringBefore(' '), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Medium, modifier = Modifier.alignByBaseline())
                if (rate != null) Text(" ${display.substringAfter(' ')}/s", Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Sparkline(Modifier.fillMaxWidth(), samples, accent, rate = true)
            Hint("累计 ${bytes(total)}")
        }
    }
}

@Composable
private fun Sparkline(modifier: Modifier, samples: List<Long>, color: Color, rate: Boolean) {
    val floor = if (rate) 60_000L else 10L
    val intervals = 60
    var pressed by remember { mutableStateOf<Float?>(null) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(samples) {
        if (samples.size > intervals) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(900, easing = LinearEasing))
        } else progress.snapTo(1f)
    }
    Box(modifier.height(40.dp).clipToBounds().pointerInput(Unit) {
        detectTapGestures(onPress = { point ->
            pressed = (point.x / size.width).coerceIn(0f, 1f)
            try { tryAwaitRelease() } finally { pressed = null }
        })
    }) {
        Canvas(Modifier.fillMaxSize().padding(vertical = 3.dp)) {
            if (samples.size < 2) return@Canvas
            val ceiling = samples.max().coerceAtLeast(floor) * 1.05f
            // Anchor the latest sample on the right and leave unsampled seconds blank.
            val step = size.width / intervals
            val start = size.width - (samples.lastIndex - 1f + progress.value) * step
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
            drawPath(line, Brush.verticalGradient(listOf(color.copy(alpha = .18f), Color.Transparent)))
        }
        pressed?.let { position ->
            val seconds = ((1f - position) * intervals).roundToInt()
            samples.getOrNull(samples.lastIndex - seconds)?.let { value ->
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.inverseSurface) {
                    val label = if (rate) bytes(value) + "/s" else value.toString()
                    Text("$seconds 秒前 · $label", Modifier.padding(5.dp), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
