package io.github.wxmyyds.proxylink

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@Composable
internal fun SubscriptionCard(subscriptions: List<SubscriptionUsage>?, error: String?) {
    val count = subscriptions?.size?.takeIf { it > 1 }
    OverviewCard("机场订阅用量", R.drawable.ic_usage, count?.let { "$it 个订阅" }) {
        subscriptions?.quotaSummary()?.let { summary ->
            Text("合计已用 ${bytes(summary.used)} / ${bytes(summary.total)}",
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        when {
            error != null -> Hint(error)
            subscriptions == null -> Hint("正在读取订阅用量…")
            subscriptions.isEmpty() -> Hint("暂无机场订阅")
            else -> subscriptions.forEachIndexed { index, usage ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Quota(usage)
            }
        }
    }
}

@Composable
private fun Quota(usage: SubscriptionUsage) {
    val colors = MaterialTheme.colorScheme
    val used = usage.used
    val total = usage.total
    val ratio = if (used != null && total != null) used.toDouble() / total else null
    val tint = if (ratio != null && ratio >= 1.0) colors.error else colors.primary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(usage.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (ratio != null) Text(String.format(Locale.ROOT, "%.1f%%", ratio * 100),
            style = MaterialTheme.typography.titleMedium, color = tint)
    }
    if (used == null && total == null && usage.upload == null && usage.download == null) {
        Hint("订阅未提供用量")
    } else {
        if (ratio != null) LinearProgressIndicator(progress = { ratio.toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(9.dp), color = tint, trackColor = colors.surfaceContainerHighest)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuotaFigure(Modifier.weight(1f), "已用", used)
            QuotaFigure(Modifier.weight(1f), "剩余", usage.remaining)
            QuotaFigure(Modifier.weight(1f), "总量", total)
        }
        Hint("↑ ${bytes(usage.upload)}    ↓ ${bytes(usage.download)}")
    }
    val expiry = usage.expiresAt?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate() }
    Hint("到期时间  ${expiry ?: "—"}")
}

@Composable
private fun QuotaFigure(modifier: Modifier, label: String, value: Long?) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Hint(label)
        Text(bytes(value), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun NetworkCard(network: LocalNetwork?) {
    OverviewCard("网络信息", R.drawable.ic_globe, "本机") {
        if (network == null) {
            Hint("暂无可用的默认网络信息")
            return@OverviewCard
        }
        var reveal by remember(network) { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(network.transport, Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.labelLarge)
            }
            Hint((if (network.validated) "系统已验证" else "系统未验证") +
                if (network.metered) " · 计量网络" else " · 非计量网络")
        }
        NetworkRow("网络接口", network.device)
        if (reveal) {
            NetworkRow("本机 IPv4", network.ipv4)
            NetworkRow("本机 IPv6", network.ipv6)
            NetworkRow("DNS", network.dns.joinToString("\n").ifBlank { null })
        }
        TextButton(onClick = { reveal = !reveal }, modifier = Modifier.align(Alignment.End)) {
            Text(if (reveal) "隐藏地址" else "查看本机地址与 DNS")
        }
    }
}

@Composable
private fun NetworkRow(label: String, value: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Hint(label)
        Text(value ?: "—", Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
    }
}
