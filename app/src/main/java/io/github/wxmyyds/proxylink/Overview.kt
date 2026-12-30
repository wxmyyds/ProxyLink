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
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
        val wide = maxWidth >= 700.dp
        LazyColumn(Modifier.fillMaxSize().testTag("overview"), state = scroll,
            contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item("connections") { ConnectionsCard(state, wide) { actions.observe(Feed.OVERVIEW) } }
            if (state.subscriptions?.isEmpty() != true) {
                item("usage") { SubscriptionCard(state.subscriptions, state.subscriptionError) }
            }
            item("stats") { StatisticsCard(state.history, state.historyError, actions) }
            item("network") { NetworkCard(state.network, actions::network) }
        }
    }
}

@Composable
internal fun OverviewCard(
    title: String, icon: Int, trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceBright, contentColor = colors.onSurface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Glyph(icon, color = colors.primary, size = 20.dp)
                SectionTitle(title, Modifier.weight(1f))
                trailing?.invoke()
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
    OverviewCard("连接", R.drawable.ic_activity, trailing = { Hint(status) }) {
        val rates: @Composable RowScope.() -> Unit = {
            RateCard(Modifier.weight(1f), false, state.traffic.map { it.up }, latest?.upTotal ?: gauge?.upload)
            RateCard(Modifier.weight(1f), true, state.traffic.map { it.down }, latest?.downTotal ?: gauge?.download)
        }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rates()
                ConnectionCount(Modifier.weight(1f), state)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = rates)
            ConnectionCount(Modifier.fillMaxWidth(), state)
        }
        val error = state.trafficError ?: state.resourcesError ?: state.memoryError
        if (error != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text("重连") }
        }
    }
}

@Composable
private fun ConnectionCount(modifier: Modifier, state: Dashboard) {
    Surface(modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("活动连接", style = MaterialTheme.typography.labelLarge)
            Text(state.resources.lastOrNull()?.connections?.toString() ?: "—",
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Light)
            Sparkline(state.resources.map { it.connections.toLong() }, MaterialTheme.colorScheme.primary, rate = false)
            Text("内存占用 ${bytes(state.memory, true)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RateCard(modifier: Modifier, download: Boolean, samples: List<Long>, total: Long?) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.large,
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
            Sparkline(samples, LocalContentColor.current, rate = true)
            Text("累计 ${bytes(total)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Sparkline(samples: List<Long>, color: Color, rate: Boolean) {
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
    Box(Modifier.fillMaxWidth().height(56.dp).clipToBounds().pointerInput(Unit) {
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
            drawPath(line, Brush.verticalGradient(listOf(color.copy(alpha = .24f), Color.Transparent)))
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
