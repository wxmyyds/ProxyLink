@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// The lazy list needs the count up front, but not the ranking until a row is shown.
@Composable
internal fun rememberRankedRows(view: HistoryView): Lazy<List<Map.Entry<String, Totals>>> =
    remember(view.rows, view.sort, view.descending) { lazy { view.rankedRows() } }

@Composable
internal fun StatisticsHeader(view: HistoryView, error: String?) {
    val sum = remember(view.rows) { view.rows.values.reduceOrNull { a, b -> a + b } }
    val since = remember(view.since) {
        if (view.since == 0L) null else {
            val start = Instant.ofEpochMilli(view.since).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            "自 $start 起"
        }
    }
    OverviewSection("连接统计") {
        if (error != null) Hint(error)
        if (sum == null) {
            StatisticRow(0, 1, "暂无连接统计数据", since)
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val style = MaterialTheme.typography.titleLarge
                val size = if (maxWidth < 328.dp * LocalDensity.current.fontScale) 18.sp else style.fontSize
                val value: @Composable (String) -> Unit = { amount ->
                    Text(amount, Modifier.widthIn(max = maxWidth * .41f), style = style, fontSize = size,
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.End, color = MaterialTheme.colorScheme.primary)
                }
                Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                    StatisticRow(0, 2, "总流量", sum.transfers()) { value(bytes(sum.total)) }
                    StatisticRow(1, 2, "连接数", since) { value(sum.count.toString()) }
                }
            }
            SectionTitle("${view.dimension.label} · ${view.rows.size} 项", Modifier.padding(top = 8.dp))
        }
    }
}

private fun Totals.transfers() = "下载 ${bytes(down)} · 上传 ${bytes(up)}"

@Composable
internal fun StatisticsDetail(index: Int, count: Int, entry: Map.Entry<String, Totals>, compact: Boolean) {
    val row = entry.value
    val total = bytes(row.total)
    val connections = "${row.count} 次连接"
    if (compact) {
        StatisticRow(index, count, entry.key, "总流量 $total · $connections\n${row.transfers()}")
    } else {
        StatisticRow(index, count, entry.key, row.transfers()) {
            Column(horizontalAlignment = Alignment.End) {
                Text(total, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Hint(connections)
            }
        }
    }
}

@Composable
private fun StatisticRow(
    index: Int, count: Int, title: String, detail: String?, trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        modifier = Modifier.fillMaxWidth().clip(rowShapes(index, count).shape),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
        headlineContent = { Text(title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = detail?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
        trailingContent = trailing,
    )
}
