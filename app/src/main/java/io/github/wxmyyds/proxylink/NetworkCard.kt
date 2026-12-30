@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SingleColumnLimit = 320.dp

@Composable
internal fun NetworkCard(state: NetworkState, request: (NetworkRequest) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Latencies(state, request)
        PublicExits(state, request)
    }
}

@Composable
private fun Latencies(state: NetworkState, request: (NetworkRequest) -> Unit) {
    val colors = MaterialTheme.colorScheme
    OverviewSection("延迟", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                state.measuring -> Hint("检测中…")
                state.samples.isEmpty() -> Hint("未检测")
            }
            ActionIcon(R.drawable.ic_speed, "检测延迟", enabled = !state.measuring, tint = colors.primary) {
                request(NetworkRequest.Measure)
            }
        }
    }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val single = width <= SingleColumnLimit
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LatencyTarget.entries.chunked(if (single) 1 else 2).forEach { pair ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { site ->
                            key(site) {
                                LatencyCard(Modifier.weight(1f).fillMaxHeight(), site.title,
                                    state.samples[site].orEmpty(), width)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PublicExits(state: NetworkState, request: (NetworkRequest) -> Unit) {
    OverviewSection("IP", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.exits.any { it.result is ExitResult.Success }) {
                TextButton(onClick = { request(NetworkRequest.ToggleVisibility) }) {
                    Text(if (state.reveal) "隐藏 IP" else "查看 IP")
                }
            }
            ActionIcon(R.drawable.ic_refresh, "查询出口", enabled = !state.checking,
                tint = MaterialTheme.colorScheme.primary) { request(NetworkRequest.Lookup) }
        }
    }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val showIcon = maxWidth >= 328.dp * LocalDensity.current.fontScale
            Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                state.exits.forEachIndexed { index, slot ->
                    val result = slot.result
                    val label = (result as? ExitResult.Success)?.label(state.reveal).orEmpty()
                    val title = "出口 ${index + 1}" + if (label.isBlank()) "" else " · $label"
                    ChoiceRow(title, index, state.exits.size, ExitApi.entries, slot.api, ExitApi::title,
                        leading = if (showIcon) ({ Glyph(R.drawable.ic_globe) }) else null, showArrow = true,
                        supporting = {
                            when (result) {
                                null -> Text("未查询")
                                ExitResult.Loading -> Text("正在查询…")
                                ExitResult.Failed -> Text("查询失败", color = MaterialTheme.colorScheme.error)
                                is ExitResult.Success -> Text(result.address(state.reveal))
                            }
                        },
                    ) { request(NetworkRequest.Select(index, it)) }
                }
            }
        }
    }
}

// Each arriving sample grows from the baseline. A new peak also rescales existing bars.
@Composable
internal fun animatedLatencyBar(sample: Int, peak: Int): State<Float> {
    val height = remember { Animatable(0f) }
    val fraction = if (sample <= 0) 1f else (sample.toFloat() / peak).coerceIn(.18f, 1f)
    val motion = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(fraction) { height.animateTo(fraction, motion) }
    return height.asState()
}

@Composable
private fun LatencyCard(modifier: Modifier, title: String, samples: List<Int>, gridWidth: Dp) {
    val single = gridWidth <= SingleColumnLimit
    val tight = !single && gridWidth < 360.dp
    val roomy = gridWidth >= 416.dp
    val stats = latencyStats(samples)
    val failures = samples.count { it <= 0 }
    val colors = MaterialTheme.colorScheme
    val text = MaterialTheme.typography
    val inset = when {
        single || roomy -> 16.dp
        tight -> 12.dp
        else -> 14.dp
    }
    Surface(modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceBright) {
        Column(Modifier.padding(start = inset, end = inset, top = if (single) 12.dp else inset, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (single) 4.dp else 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, Modifier.weight(1f), style = if (tight) text.titleSmall else text.titleMedium)
                val size = when {
                    roomy -> 24.sp
                    tight -> 18.sp
                    else -> 20.sp
                }
                when {
                    stats != null -> Text(metric("${stats.avg} ms", text.labelMedium), color = colors.primary,
                        style = text.titleMedium, fontSize = size, letterSpacing = (-.4).sp)
                    failures == NETWORK_ROUNDS -> Text("全部失败", style = text.labelMedium, color = colors.error)
                    else -> Text("—", style = text.titleMedium, color = colors.primary)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(if (roomy) 20.dp else 10.dp)) {
                val style = if (roomy) text.bodyMedium else text.bodySmall
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val max = stats?.let { "${it.max} ms" } ?: "—"
                    val min = stats?.let { "${it.min} ms" } ?: "—"
                    Text("Max $max", style = style, color = colors.onSurfaceVariant)
                    Text("Min $min", style = style, color = colors.onSurfaceVariant)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.BottomEnd) {
                    LatencyBars(Modifier.widthIn(max = 108.dp).fillMaxWidth().padding(bottom = 2.dp)
                        .height(if (roomy) 38.dp else 32.dp), samples, stats?.max ?: 1)
                }
            }
            if (failures in 1 until NETWORK_ROUNDS) {
                Text("$failures 次失败", style = text.bodySmall, color = colors.error)
            }
        }
    }
}

@Composable
private fun LatencyBars(modifier: Modifier, samples: List<Int>, peak: Int) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val heights = samples.map { animatedLatencyBar(it, peak) }
    Canvas(modifier.semantics {
        if (samples.isNotEmpty()) {
            contentDescription = samples.joinToString("、") { if (it > 0) "$it 毫秒" else "失败" }
        }
    }) {
        val step = size.width / NETWORK_ROUNDS
        val width = (step - 2.dp.toPx()).coerceAtLeast(step * .55f)
        repeat(NETWORK_ROUNDS) { i ->
            val sample = samples.getOrNull(i)
            val color = when {
                sample == null -> colors.surfaceContainerHighest
                sample <= 0 -> colors.error.copy(alpha = .4f)
                sample >= 800 -> colors.error
                sample >= 400 -> if (dark) Color(0xFFFFCA80) else Color(0xFF895000)
                else -> colors.primary.copy(alpha = if (i == samples.lastIndex) 1f else .38f + i * .055f)
            }
            val height = size.height * (heights.getOrNull(i)?.value?.coerceIn(0f, 1f) ?: .18f)
            drawRoundRect(color, Offset(step * i, size.height - height), Size(width, height),
                cornerRadius = CornerRadius(width / 2))
        }
    }
}
