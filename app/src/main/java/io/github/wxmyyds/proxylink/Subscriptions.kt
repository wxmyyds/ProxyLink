@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun relativeUpdateTime(updatedAt: Long, now: Long): String? {
    val seconds = now - updatedAt
    return when {
        seconds < 0 -> null
        seconds < 60 -> "刚刚"
        seconds < 3_600 -> "${seconds / 60} 分钟前"
        seconds < 86_400 -> "${seconds / 3_600} 小时前"
        else -> "${seconds / 86_400} 天前"
    }
}

@Composable
internal fun SubscriptionsPage(
    state: Dashboard, scroll: LazyListState, active: Boolean, onUpdate: (ProxyProvider) -> Unit,
) {
    val subscriptions = state.subscriptions
    var confirmation by remember(active, state.session, subscriptions) { mutableStateOf<ProxyProvider?>(null) }
    // One foreground clock for the whole list. Never refresh the controller to age a label.
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1_000) }
    if (active && subscriptions?.any { it.updatedAt != null } == true) {
        val scope = rememberCoroutineScope()
        LifecycleStartEffect(subscriptions) {
            val clock = scope.launch {
                while (isActive) {
                    now = System.currentTimeMillis() / 1_000
                    delay(60_000)
                }
            }
            onStopOrDispose { clock.cancel() }
        }
    }
    val total = remember(subscriptions) { subscriptions?.mapNotNull { it.usage }?.quotaSummary() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("subscriptions"), state = scroll,
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap),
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
                    }) { index, provider ->
                        ProviderCard(provider, now, index, subscriptions.size, enabled = active && !state.busy,
                            updating = state.updatingProvider != null && state.updatingProvider == provider.updateKey,
                            onUpdate = { confirmation = provider })
                    }
                    if (total != null) item("summary") {
                        QuotaSummary(total)
                    }
                }
            }
        }
        // Visual placeholder only. Do not advertise a working write action to accessibility services.
        SmallExtendedFloatingActionButton(
            expanded = !scroll.canScrollBackward,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).clearAndSetSemantics {
                role = Role.Button
                contentDescription = "添加订阅"
                disabled()
            },
            icon = { Glyph(R.drawable.ic_add) }, text = { Text("添加订阅") }, onClick = {},
        )
    }
    val target = confirmation ?: return
    AlertDialog(
        onDismissRequest = { confirmation = null },
        title = { Text("更新订阅？") },
        text = { Text(target.name) },
        confirmButton = {
            TextButton(enabled = active && !state.busy, onClick = {
                confirmation = null
                onUpdate(target)
            }) { Text("确认更新") }
        },
        dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } },
    )
}

// ColdFront's SavedDeviceCard layout: grouped, non-clickable surfaces with a separate action.
@Composable
private fun ProviderCard(
    provider: ProxyProvider, now: Long, index: Int, count: Int,
    enabled: Boolean, updating: Boolean, onUpdate: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val updated = provider.updatedAt?.let { relativeUpdateTime(it, now) }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("subscription-card")
            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
        shape = rowShapes(index, count).shape,
        color = colors.surfaceBright, contentColor = colors.onSurface,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(provider.name, Modifier.weight(1f, fill = false), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    provider.vehicle?.let { type ->
                        Text(type.uppercase(), Modifier.testTag("subscription-type")
                            .background(colors.secondaryContainer, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp), maxLines = 1,
                            color = colors.onSecondaryContainer, style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (updating) {
                    Box(Modifier.size(48.dp).semantics { contentDescription = "正在更新订阅 ${provider.name}" },
                        contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(24.dp)) }
                } else if (provider.updateKey != null) {
                    ActionIcon(R.drawable.ic_sync, "更新订阅 ${provider.name}", enabled = enabled,
                        tint = colors.onSurfaceVariant, onClick = onUpdate)
                }
            }
            QuotaProgress(provider.usage) {
                provider.expire?.let {
                    val date = if (it == 0L) "不限时"
                        else Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate().toString()
                    Text("到期时间：$date", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (updated != null) {
                    Text("更新于：$updated", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun QuotaProgress(usage: SubscriptionUsage?, details: @Composable () -> Unit) {
    val percentage = usage?.percentage
    if (usage == null || percentage == null) {
        details()
        return
    }
    val percent = percentage.toFloat()
    val colors = MaterialTheme.colorScheme
    val tint = when {
        percent >= 90 -> colors.error
        percent >= 70 -> if (colors.surface.luminance() < .5f) Color(0xFFFFCA80) else Color(0xFF895000)
        else -> colors.primary
    }
    val label = "${percentage.toPlainString()}%"
    FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).width(IntrinsicSize.Max), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            details()
        }
        Text(label, color = tint, style = MaterialTheme.typography.titleMedium)
    }
    LinearProgressIndicator(
        progress = { (percent / 100).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(8.dp).semantics {
            contentDescription = "流量使用进度"
            stateDescription = "已用 ${bytes(usage.used, true)} / ${bytes(usage.total, true)}" +
                "（$label），剩余 ${bytes(usage.remaining, true)}"
        },
        color = tint, trackColor = colors.outlineVariant,
    )
}

@Composable
private fun QuotaSummary(usage: SubscriptionUsage) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QuotaProgress(usage) {
            Text("已知额度合计", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}
