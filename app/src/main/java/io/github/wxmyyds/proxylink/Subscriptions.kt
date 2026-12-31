@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.text.font.FontWeight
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
        LazyColumn(
            Modifier.fillMaxSize().testTag("subscriptions"), state = scroll,
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.subscriptionError != null -> item { Hint(state.subscriptionError) }
                subscriptions == null -> item { Hint("正在读取订阅…") }
                subscriptions.isEmpty() -> item {
                    EmptyState(R.drawable.ic_cloud_download, "暂无订阅")
                }
                else -> {
                    itemsIndexed(subscriptions, key = { index, provider ->
                        "provider:$index:${provider.name}"
                    }) { _, provider ->
                        ProviderCard(provider)
                    }
                    if (total != null) item("summary") {
                        QuotaSummary(total)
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
    Surface(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceBright,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    Modifier.size(40.dp), shape = MaterialTheme.shapes.medium,
                    color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer,
                ) { Box(contentAlignment = Alignment.Center) {
                    Glyph(R.drawable.ic_cloud_download, size = 23.dp)
                } }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(provider.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("代理提供商", style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                }
                provider.vehicle?.let { type ->
                    Text(type.uppercase(), Modifier.background(colors.secondaryContainer, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                        color = colors.onSecondaryContainer, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (provider.expire != null || provider.updatedAt != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    provider.updatedAt?.let {
                        Hint("更新于：${updateFormat.format(Instant.ofEpochSecond(it).atZone(zone))}",
                            Modifier.weight(1f))
                    }
                    provider.expire?.let {
                        val date = if (it == 0L) "不限时"
                        else Instant.ofEpochSecond(it).atZone(zone).toLocalDate().toString()
                        Hint("到期时间：$date", Modifier.weight(1f))
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            QuotaBlock(provider.usage)
            provider.nodes?.let { NodeSummary(it) } ?: MissingNodes()
        }
    }
}

@Composable
private fun MissingNodes() {
    Text("节点状态暂不可用", color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun QuotaBlock(usage: SubscriptionUsage?) {
    if (usage == null) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("流量额度", style = MaterialTheme.typography.labelLarge)
            Hint("未提供额度信息")
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    val percentage = usage.percentage
    if (percentage == null) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("流量额度", style = MaterialTheme.typography.labelLarge)
            Hint("已用流量：${bytes(usage.used, true)}")
        }
        return
    }
    val percent = percentage.toFloat()
    val tint = when {
        percent >= 90 -> colors.error
        percent >= 70 -> if (colors.surface.luminance() < .5f) Color(0xFFFFCA80) else Color(0xFF895000)
        else -> colors.primary
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("流量额度", style = MaterialTheme.typography.labelLarge)
                Text("${bytes(usage.used, true)} / ${bytes(usage.total, true)}",
                    style = MaterialTheme.typography.titleMedium)
            }
            Text("${percentage.toPlainString()}%", color = tint,
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        LinearProgressIndicator(progress = { (percent / 100).coerceIn(0f, 1f) },
            Modifier.fillMaxWidth().height(6.dp), color = tint, trackColor = colors.outlineVariant)
        Hint("剩余流量：${bytes(usage.remaining, true)}")
    }
}

@Composable
private fun NodeSummary(nodes: ProviderNodes) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("可用节点 ${nodes.available}/${nodes.total}", Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge)
            val other = listOfNotNull(
                if (nodes.failed > 0) "${nodes.failed} 不可用" else null,
                if (nodes.untested > 0) "${nodes.untested} 未测" else null,
            )
            if (other.isNotEmpty()) Hint(other.joinToString(" · "))
        }
        if (nodes.total > 0) Row(Modifier.fillMaxWidth().height(6.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (nodes.available > 0) Spacer(Modifier.weight(nodes.available.toFloat()).fillMaxHeight()
                .background(colors.primary, CircleShape))
            if (nodes.failed > 0) Spacer(Modifier.weight(nodes.failed.toFloat()).fillMaxHeight()
                .background(colors.error, CircleShape))
            if (nodes.untested > 0) Spacer(Modifier.weight(nodes.untested.toFloat()).fillMaxHeight()
                .background(colors.outlineVariant, CircleShape))
        }
    }
}

@Composable
private fun QuotaSummary(usage: SubscriptionUsage) {
    Surface(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("已知额度合计", style = MaterialTheme.typography.titleMedium)
            QuotaBlock(usage)
        }
    }
}
