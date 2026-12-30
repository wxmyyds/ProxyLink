package io.github.wxmyyds.proxylink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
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
    OverviewCard("网络信息", R.drawable.ic_globe, if (state.authorized) "本次已授权" else "按需检测") {
        if (!state.authorized) Hint("检测会向第三方站点暴露当前出口 IP，确认授权前不会发起请求。")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("HTTPS 延迟", style = MaterialTheme.typography.titleSmall)
                Hint("最小 / 平均 / 最大 · ms")
            }
            FilledTonalButton(onClick = { request(NetworkRequest.Measure) }, enabled = !state.measuring) {
                Text(when {
                    state.measuring -> "检测中…"
                    state.samples.isEmpty() -> "检测延迟"
                    else -> "重新检测"
                })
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
        val checking = state.exits.any { it.result == ExitResult.Loading }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("公共出口", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { request(NetworkRequest.ToggleVisibility) },
                enabled = state.exits.any { it.result is ExitResult.Success }) {
                Text(if (state.reveal) "隐藏 IP" else "查看 IP")
            }
            FilledTonalButton(onClick = { request(NetworkRequest.Lookup) }, enabled = !checking) {
                Text(when {
                    checking -> "查询中…"
                    state.exits.all { it.result == null } -> "查询出口"
                    else -> "重查出口"
                })
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            state.exits.forEachIndexed { index, slot ->
                Surface(shape = groupedShape(index, state.exits.size), color = MaterialTheme.colorScheme.surfaceContainer) {
                    ExitRow(index, slot, state.reveal) { request(NetworkRequest.Select(index, it)) }
                }
            }
        }
        if (state.authorized) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("切换接口只查询对应出口。离开概览即清除授权和结果。", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { request(NetworkRequest.Revoke) }) { Text("停止并清除") }
            }
        }
    }
    state.pending?.let { NetworkConsentDialog(it, request) }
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
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = colors.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(target.title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Hint("${samples.size}/$NETWORK_ROUNDS")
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
            } else if (samples.isEmpty()) Hint(if (values == null) "未检测" else "检测中…")
            if (failures > 0) Text(if (failures == NETWORK_ROUNDS) "全部失败" else "$failures 次失败",
                style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
    }
}

@Composable
private fun ExitRow(index: Int, slot: ExitSlot, reveal: Boolean, select: (ExitApi) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("出口 ${index + 1}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Box {
                TextButton(onClick = { expanded = true }) {
                    Text(slot.api.title)
                    Glyph(R.drawable.ic_right, "切换出口 ${index + 1} 的查询接口", Modifier.rotate(90f), size = 18.dp)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    ExitApi.entries.forEach { api ->
                        DropdownMenuItem(text = { Text(api.title) }, onClick = { expanded = false; select(api) },
                            trailingIcon = { if (api == slot.api) Glyph(R.drawable.ic_check, "已选中", size = 18.dp) })
                    }
                }
            }
        }
        when (val result = slot.result) {
            null -> Hint("未查询")
            ExitResult.Loading -> Hint("正在查询…")
            ExitResult.Failed -> Text("查询失败，请重查或切换接口", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
            is ExitResult.Success -> Text(result.display(reveal), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun NetworkConsentDialog(consent: NetworkConsent, request: (NetworkRequest) -> Unit) {
    val action = when (val probe = consent.probe) {
        NetworkRequest.Measure -> "检测四个站点的延迟"
        NetworkRequest.Lookup -> "查询两个公共出口"
        is NetworkRequest.Select -> "通过 ${probe.api.title} 查询出口 ${probe.slot + 1}"
    }
    AlertDialog(
        onDismissRequest = { request(NetworkRequest.Dismiss) },
        title = { Text("允许第三方网络检测？") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("确认后将$action。第三方站点能看到你的出口 IP。仅发送独立的 HTTPS 请求，不发送控制器数据或密钥。")
                Text("延迟检测会向以下站点各请求 $NETWORK_ROUNDS 次图标：\n" +
                    LatencyTarget.entries.joinToString("\n") { "${it.title} · ${it.host}" })
                Text("出口查询只访问所选接口，切换接口会查询该出口。可选站点：\n" +
                    ExitApi.entries.joinToString("\n") { it.host })
                Text("仅在本次概览会话中按需检测，可随时停止并清除。")
            }
        },
        confirmButton = { Button(onClick = { request(NetworkRequest.Confirm(consent)) }) { Text("同意并检测") } },
        dismissButton = { TextButton(onClick = { request(NetworkRequest.Dismiss) }) { Text("取消") } },
    )
}
