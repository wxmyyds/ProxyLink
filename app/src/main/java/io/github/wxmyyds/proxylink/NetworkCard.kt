@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun NetworkCard(state: NetworkState, wide: Boolean, request: (NetworkRequest) -> Unit) {
    if (wide) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.weight(1f)) { Latencies(state, request) }
            Box(Modifier.weight(1f)) { PublicExits(state, request) }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Latencies(state, request)
            PublicExits(state, request)
        }
    }
}

@Composable
private fun Latencies(state: NetworkState, request: (NetworkRequest) -> Unit) {
    OverviewSection("HTTPS 延迟", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Hint(when {
                state.samples.isEmpty() -> "未检测"
                state.measuring -> "检测中…"
                else -> "平均值"
            })
            ActionIcon(R.drawable.ic_speed, "检测延迟", enabled = !state.measuring) {
                request(NetworkRequest.Measure)
            }
        }
    }) {
        if (state.samples.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 328.dp * LocalDensity.current.fontScale
            Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                LatencyTarget.entries.forEachIndexed { index, target ->
                    LatencyRow(target, index, state.samples[target].orEmpty(), compact)
                }
            }
        }
    }
}

@Composable
private fun PublicExits(state: NetworkState, request: (NetworkRequest) -> Unit) {
    OverviewSection("公共出口", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.exits.any { it.result is ExitResult.Success }) {
                TextButton(onClick = { request(NetworkRequest.ToggleVisibility) }) {
                    Text(if (state.reveal) "隐藏 IP" else "查看 IP")
                }
            }
            ActionIcon(R.drawable.ic_refresh, "查询出口", enabled = !state.checking) {
                request(NetworkRequest.Lookup)
            }
        }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
            state.exits.forEachIndexed { index, slot ->
                ChoiceRow("出口 ${index + 1}", index, state.exits.size, ExitApi.entries, slot.api, ExitApi::title,
                    supporting = slot.result?.let { result ->
                        {
                            when (result) {
                                ExitResult.Loading -> Text("正在查询…")
                                ExitResult.Failed -> Text("查询失败", color = MaterialTheme.colorScheme.error)
                                is ExitResult.Success -> Text(result.display(state.reveal))
                            }
                        }
                    },
                ) { request(NetworkRequest.Select(index, it)) }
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
private fun LatencyRow(target: LatencyTarget, index: Int, samples: List<Int>, compact: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val stats = latencyStats(samples)
    val failures = samples.count { it <= 0 }
    val label = when {
        stats != null -> "${stats.avg} ms"
        failures == NETWORK_ROUNDS -> "全部失败"
        else -> "${samples.size}/$NETWORK_ROUNDS"
    }
    ExpandableRow(
        target.title, expanded, { expanded = !expanded }, index = index, count = LatencyTarget.entries.size,
        supporting = if (compact || expanded || failures in 1 until NETWORK_ROUNDS) ({
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (compact) LatencyBars(Modifier.fillMaxWidth(), samples, stats?.max ?: 1)
                if (expanded) {
                    if (stats != null) Hint("最小 ${stats.min} ms · 最大 ${stats.max} ms")
                    Hint("已检测 ${samples.size}/$NETWORK_ROUNDS")
                }
                if (failures in 1 until NETWORK_ROUNDS) {
                    Text("$failures 次失败", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
        }) else null,
        trailing = {
            if (!compact) LatencyBars(Modifier.width(80.dp), samples, stats?.max ?: 1)
            Text(label, Modifier.widthIn(min = 64.dp * LocalDensity.current.fontScale), textAlign = TextAlign.End,
                color = if (failures == NETWORK_ROUNDS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelLarge)
        },
    )
}

@Composable
private fun LatencyBars(modifier: Modifier, samples: List<Int>, peak: Int) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val heights = samples.map { animatedLatencyBar(it, peak) }
    Canvas(modifier.height(24.dp).semantics {
        if (samples.isNotEmpty()) {
            contentDescription = samples.joinToString("、") { if (it > 0) "$it 毫秒" else "失败" }
        }
    }) {
        val step = size.width / NETWORK_ROUNDS
        repeat(NETWORK_ROUNDS) { i ->
            val sample = samples.getOrNull(i)
            val color = when {
                sample == null -> colors.outlineVariant
                sample <= 0 -> colors.error.copy(alpha = .4f)
                sample >= 800 -> colors.error
                sample >= 400 -> if (dark) Color(0xFFFFCA80) else Color(0xFF895000)
                else -> colors.primary
            }
            val height = size.height * (heights.getOrNull(i)?.value?.coerceIn(0f, 1f) ?: .18f)
            drawRoundRect(color, Offset(step * i, size.height - height), Size(step * .7f, height),
                cornerRadius = CornerRadius(2.dp.toPx()))
        }
    }
}
