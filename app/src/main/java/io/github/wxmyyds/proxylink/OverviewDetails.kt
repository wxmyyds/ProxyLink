@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SubscriptionsPage(state: Dashboard, scroll: LazyListState) {
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp)) {
        item {
            if (state.subscriptions?.isEmpty() == true) {
                EmptyState(R.drawable.ic_subscriptions, "暂无可用的订阅用量")
            } else SubscriptionSection(state.subscriptions, state.subscriptionError)
        }
    }
}

@Composable
internal fun SubscriptionSection(
    subscriptions: List<SubscriptionUsage>?, error: String?, summaryOnly: Boolean = false,
) {
    OverviewSection("机场订阅用量") {
        when {
            error != null -> Hint(error)
            subscriptions == null -> Hint("正在读取订阅用量…")
            summaryOnly -> {
                val usage = subscriptions.singleOrNull() ?: subscriptions.quotaSummary()
                if (usage != null) Quota(usage) else Hint("无法合计用量，请到订阅页查看明细")
            }
            else -> {
                subscriptions.quotaSummary()?.let { Quota(it) }
                Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                    subscriptions.forEachIndexed { index, usage -> Quota(usage, index, subscriptions.size) }
                }
            }
        }
    }
}

@Composable
private fun Quota(usage: SubscriptionUsage, index: Int = 0, count: Int = 1) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val percent = usage.percentage.toFloat()
    val color = when {
        percent >= 90 -> colors.error
        percent >= 70 -> if (dark) Color(0xFFFFCA80) else Color(0xFF895000)
        else -> if (dark) Color(0xFF88DFAE) else Color(0xFF006D42)
    }
    Surface(shape = rowShapes(index, count).shape, color = colors.surfaceBright) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(usage.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge)
                Text("${usage.percentage.toPlainString()}%", color = color, style = MaterialTheme.typography.labelLarge)
            }
            Row {
                Text(bytes(usage.used, true), Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineSmall)
                Text(" / ${bytes(usage.total, true)}", Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            LinearProgressIndicator(progress = { (percent / 100).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(), color = color, trackColor = colors.outlineVariant)
            Hint("剩余流量：${bytes(usage.remaining, true)}")
        }
    }
}
