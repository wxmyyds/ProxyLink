package io.github.wxmyyds.proxylink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun LiveTraffic(
    state: Dashboard, width: Dp, wide: Boolean, paused: List<Traffic>?,
    pause: (List<Traffic>?) -> Unit, retry: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val background = if (dark) lerp(colors.onPrimary, colors.primary, .10f)
        else lerp(colors.primary, Color.Black, .09f)
    val foreground = if (dark) lerp(Color.White, colors.primary, .16f) else Color.White
    val upload = lerp(Color(0xFFFFCFE8), colors.tertiaryFixed, .35f)
    val subtle = lerp(foreground, background, .16f)
    val narrow = width < 328.dp
    val inset = if (narrow) 16.dp else 20.dp
    val gauge = state.resources.lastOrNull()
    val live = paused ?: state.traffic
    // Reading a point pins its time window, not the controller subscription.
    var age by remember(state.session, live.isEmpty(), paused) { mutableStateOf<Int?>(null) }
    val samples = if (age == null) live else remember { live }
    val latest = samples.lastOrNull()
    val reading = samples.getOrNull(samples.lastIndex - (age ?: 0))
    val label = when {
        state.trafficError != null -> "流量已中断"
        latest == null -> "等待流量数据"
        (age ?: 0) > 0 -> "$age 秒前"
        paused != null -> "已暂停"
        age != null -> "现在"
        else -> "近 60 秒"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
            color = background, contentColor = foreground) {
            Column(Modifier.padding(start = inset, end = inset, top = if (wide) 12.dp else 8.dp, bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("实时流量", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    Text(label, style = MaterialTheme.typography.labelMedium, color = subtle)
                    ActionIcon(if (paused == null) R.drawable.ic_pause else R.drawable.ic_play,
                        if (paused == null) "暂停曲线" else "继续曲线", enabled = latest != null, tint = subtle) {
                        age = null
                        pause(if (paused == null) state.traffic else null)
                    }
                }
                val rates: @Composable (Modifier) -> Unit = { modifier ->
                    Rate(modifier, true, reading?.down, latest?.downTotal ?: gauge?.download, foreground, subtle, width)
                    Rate(modifier, false, reading?.up, latest?.upTotal ?: gauge?.upload, upload, subtle, width)
                }
                Spacer(Modifier.height(4.dp))
                if (width < 260.dp) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    rates(Modifier.fillMaxWidth())
                } else Row(horizontalArrangement = Arrangement.spacedBy(if (narrow) 6.dp else 12.dp)) {
                    rates(Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                val chartHeight = when {
                    wide -> 136.dp
                    width >= 440.dp -> 122.dp
                    else -> 96.dp
                }
                TrafficPlot(Modifier.fillMaxWidth().height(chartHeight), samples, age, paused != null,
                    background, foreground, upload) { age = it }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    CompositionLocalProvider(LocalContentColor provides subtle) {
                        Text("60 秒前", style = MaterialTheme.typography.bodySmall)
                        if (width >= 260.dp) Text("30 秒前", style = MaterialTheme.typography.bodySmall)
                        Text(if (paused == null) "现在" else "暂停处", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        val stack = width < 260.dp
        val instruments: @Composable (Modifier) -> Unit = { modifier ->
            Instrument(modifier, "活动连接", gauge?.connections?.toString() ?: "—", narrow, stack, true) {
                if (state.resources.isNotEmpty()) ConnectionsPlot(state.resources, width)
            }
            Instrument(modifier, "内存占用", bytes(state.memory, true), narrow, stack, false) {
                Glyph(R.drawable.ic_chip, color = colors.primary)
            }
        }
        if (stack) Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
            instruments(Modifier.fillMaxWidth())
        } else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(RowGap)) {
            instruments(Modifier.weight(1f).fillMaxHeight())
        }
        val error = state.trafficError ?: state.resourcesError ?: state.memoryError
        if (error != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(error, Modifier.weight(1f), color = colors.error)
            TextButton(onClick = retry) { Text("重连") }
        }
    }
}

internal fun metric(value: String, unit: TextStyle) = buildAnnotatedString {
    append(value.substringBefore(' '))
    if (' ' in value) withStyle(unit.toSpanStyle()) { append(" " + value.substringAfter(' ')) }
}

@Composable
private fun Rate(modifier: Modifier, download: Boolean, rate: Long?, total: Long?,
                 color: Color, subtle: Color, width: Dp) {
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (download) R.drawable.ic_down else R.drawable.ic_up, size = 18.dp, color = color)
            Text(if (download) "下载" else "上传", style = MaterialTheme.typography.labelLarge, color = color)
            Canvas(Modifier.size(16.dp, 2.dp)) {
                drawLine(color, Offset(0f, center.y), Offset(size.width, center.y), size.height,
                    pathEffect = if (download) null else uploadDash())
            }
        }
        val value = if (rate == null || rate < 0) "—" else "${bytes(rate)}/s"
        val font = (width.value * .09f).coerceIn(26f, 36f)
        Text(metric(value, MaterialTheme.typography.labelLarge), Modifier.padding(vertical = 2.dp),
            color = color, style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Medium, fontSize = font.sp, lineHeight = (font * 1.25f).sp,
            letterSpacing = (-.035f * font).sp)
        Text("累计 ${bytes(total)}", style = MaterialTheme.typography.labelMedium, color = subtle)
    }
}

@Composable
private fun Instrument(modifier: Modifier, title: String, value: String, narrow: Boolean,
                       stack: Boolean, first: Boolean, graphic: @Composable () -> Unit) {
    val shape = when {
        stack && first -> RoundedCornerShape(16.dp, 16.dp, 4.dp, 4.dp)
        stack -> RoundedCornerShape(4.dp, 4.dp, 16.dp, 16.dp)
        first -> RoundedCornerShape(16.dp, 4.dp, 4.dp, 16.dp)
        else -> RoundedCornerShape(4.dp, 16.dp, 16.dp, 4.dp)
    }
    Surface(modifier, shape = shape, color = MaterialTheme.colorScheme.surfaceBright) {
        Row(Modifier.padding(horizontal = if (narrow) 12.dp else 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(metric(value, MaterialTheme.typography.labelLarge),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
            }
            if (!narrow) graphic()
        }
    }
}
