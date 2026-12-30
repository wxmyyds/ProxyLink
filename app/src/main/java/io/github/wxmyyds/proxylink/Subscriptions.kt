package io.github.wxmyyds.proxylink

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val updateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

@Composable
internal fun SubscriptionsPage(state: Dashboard, scroll: LazyListState) {
    val subscriptions = state.subscriptions
    val total = remember(subscriptions) { subscriptions?.mapNotNull { it.usage }?.quotaSummary() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().testTag("subscriptions"), state = scroll,
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                state.subscriptionError != null -> item { Hint(state.subscriptionError) }
                subscriptions == null -> item { Hint("正在读取订阅…") }
                subscriptions.isEmpty() -> item { EmptyState(R.drawable.ic_cloud_download, "暂无订阅") }
                else -> {
                    items(subscriptions) { provider -> ProviderCard(provider) }
                    if (total != null) item("summary") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("已知额度合计", style = MaterialTheme.typography.titleMedium)
                            Quota(total)
                        }
                    }
                }
            }
        }
        // Visual placeholder only. Do not advertise a working write action to accessibility services.
        ExtendedFloatingActionButton(
            expanded = !scroll.canScrollBackward,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).clearAndSetSemantics {
                role = Role.Button
                contentDescription = "添加订阅"
                disabled()
            },
            icon = { Glyph(R.drawable.ic_add) }, text = { Text("添加订阅") }, onClick = {},
        )
    }
}

// Read-only adaptation of zashboard's ProxyProvider card. All metadata comes from the same snapshot.
@Composable
private fun ProviderCard(provider: ProxyProvider) {
    val colors = MaterialTheme.colorScheme
    val zone = ZoneId.systemDefault()
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceBright)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(provider.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge)
                provider.vehicle?.let { type ->
                    Text(type.uppercase(), Modifier.background(colors.secondaryContainer, CircleShape)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                        color = colors.onSecondaryContainer, style = MaterialTheme.typography.labelMedium)
                }
            }
            provider.usage?.let { Quota(it) }
            if (provider.expire != null || provider.updatedAt != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    provider.expire?.let {
                        val date = if (it == 0L) "不限时" else Instant.ofEpochSecond(it).atZone(zone).toLocalDate().toString()
                        Hint("到期时间：$date")
                    }
                    provider.updatedAt?.let { Hint("更新于：${updateFormat.format(Instant.ofEpochSecond(it).atZone(zone))}") }
                }
            }
            provider.nodes?.let {
                HorizontalDivider(color = colors.outlineVariant)
                NodeSummary(it)
            }
        }
    }
}

@Composable
private fun NodeSummary(nodes: ProviderNodes) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("可用节点 ${nodes.available}/${nodes.total}", Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge)
            val other = listOfNotNull(
                if (nodes.failed > 0) "${nodes.failed} 不可用" else null,
                if (nodes.untested > 0) "${nodes.untested} 未测" else null,
            )
            if (other.isNotEmpty()) Hint(other.joinToString(" · "))
        }
        if (nodes.total > 0) Row(Modifier.fillMaxWidth().height(8.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            fun segment(count: Int, color: Color) = Modifier.weight(count.toFloat()).fillMaxHeight()
                .background(color, CircleShape)
            if (nodes.available > 0) Spacer(segment(nodes.available, colors.primary))
            if (nodes.failed > 0) Spacer(segment(nodes.failed, colors.error))
            if (nodes.untested > 0) Spacer(segment(nodes.untested, colors.outlineVariant))
        }
    }
}

@Composable
private fun Quota(usage: SubscriptionUsage) {
    val colors = MaterialTheme.colorScheme
    val percentage = usage.percentage
    if (percentage == null) {
        Hint("已用流量：${bytes(usage.used, true)}")
        return
    }
    val percent = percentage.toFloat()
    val tint = when {
        percent >= 90 -> colors.error
        percent >= 70 -> if (colors.surface.luminance() < .5f) Color(0xFFFFCA80) else Color(0xFF895000)
        else -> colors.primary
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${bytes(usage.used, true)} / ${bytes(usage.total, true)}", Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium)
            Text("${percentage.toPlainString()}%", color = tint, style = MaterialTheme.typography.labelLarge)
        }
        LinearProgressIndicator(progress = { (percent / 100).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(), color = tint, trackColor = colors.outlineVariant)
        Hint("剩余流量：${bytes(usage.remaining, true)}")
    }
}
