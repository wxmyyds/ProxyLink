@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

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
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun NetworkCard(state: NetworkState, request: (NetworkRequest) -> Unit) {
    OverviewCard("网络信息", R.drawable.ic_globe, trailing = {
        if (state.samples.isNotEmpty() || state.exits.any { it.result != null }) {
            ActionIcon(R.drawable.ic_clear, "停止并清除") { request(NetworkRequest.Clear) }
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("HTTPS 延迟", style = MaterialTheme.typography.titleSmall)
                Hint("最小 / 平均 / 最大 · ms")
            }
            ActionIcon(R.drawable.ic_speed, "检测延迟", enabled = !state.measuring, tonal = true) {
                request(NetworkRequest.Measure)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 280.dp * LocalDensity.current.fontScale) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LatencyTarget.entries.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { target ->
                            LatencyTile(Modifier.weight(1f), target, state.samples[target])
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("公共出口", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (state.exits.any { it.result is ExitResult.Success }) {
                TextButton(onClick = { request(NetworkRequest.ToggleVisibility) }) {
                    Text(if (state.reveal) "隐藏 IP" else "查看 IP")
                }
            }
            FilledTonalButton(onClick = { request(NetworkRequest.Lookup) },
                shapes = ButtonDefaults.shapes(), enabled = !state.checking) {
                Text(if (state.checking) "查询中…" else "查询出口")
            }
        }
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

@Composable
private fun LatencyTile(modifier: Modifier, target: LatencyTarget, values: List<Int>?) {
    val samples = values.orEmpty()
    val stats = latencyStats(samples)
    val failures = samples.count { it <= 0 }
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    fun tint(value: Int) = when {
        value >= 800 -> colors.error
        value >= 400 -> if (dark) Color(0xFFFFCA80) else Color(0xFF895000)
        else -> if (dark) Color(0xFF88DFAE) else Color(0xFF006D42)
    }
    Surface(modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(target.title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                if (values != null) Hint("${samples.size}/$NETWORK_ROUNDS")
            }
            Canvas(Modifier.fillMaxWidth().height(32.dp).semantics {
                if (samples.isNotEmpty()) {
                    contentDescription = samples.joinToString("、") { if (it > 0) "$it 毫秒" else "失败" }
                }
            }) {
                val step = size.width / NETWORK_ROUNDS
                val ceiling = stats?.max ?: 1
                repeat(NETWORK_ROUNDS) { i ->
                    val sample = samples.getOrNull(i)
                    val percent = when {
                        sample == null -> 18
                        sample <= 0 -> 100
                        else -> (100f * sample / ceiling).roundToInt().coerceAtLeast(18)
                    }
                    val color = when {
                        sample == null -> colors.onSurface.copy(alpha = .1f)
                        sample <= 0 -> colors.error.copy(alpha = .4f)
                        else -> tint(sample)
                    }
                    val height = size.height * percent / 100f
                    drawRoundRect(color, Offset(step * i, size.height - height), Size(step * .8f, height),
                        cornerRadius = CornerRadius(2.dp.toPx()))
                }
            }
            if (stats != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(stats.min, stats.avg, stats.max).forEach { value ->
                        Text(value.toString(), color = tint(value), style = MaterialTheme.typography.labelMedium)
                    }
                }
            } else if (values != null && samples.isEmpty()) Hint("检测中…")
            if (failures > 0) Text(if (failures == NETWORK_ROUNDS) "全部失败" else "$failures 次失败",
                style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
    }
}
