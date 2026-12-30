@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class HistorySort(val label: String) {
    NAME("名称"), DOWNLOAD("下载"), UPLOAD("上传"), TOTAL("总流量"), COUNT("连接数"),
}

// The overview's lazy list needs the row count up front, but not the ranking until a row is shown.
@Composable
internal fun rememberRankedRows(view: HistoryView, sort: HistorySort, descending: Boolean) =
    remember(view.rows, sort, descending) {
        lazy {
            val comparator: Comparator<Map.Entry<String, Totals>> = when (sort) {
                HistorySort.NAME -> compareBy { it.key }
                HistorySort.DOWNLOAD -> compareBy { it.value.down }
                HistorySort.UPLOAD -> compareBy { it.value.up }
                HistorySort.TOTAL -> compareBy { it.value.total }
                HistorySort.COUNT -> compareBy { it.value.count }
            }
            val order = if (descending) comparator.reversed() else comparator
            view.rows.entries.sortedWith(order.thenBy { it.key })
        }
    }

@Composable
internal fun StatisticsHeader(
    view: HistoryView, error: String?, clearHistory: () -> Unit,
    sort: HistorySort, descending: Boolean, onSort: (HistorySort) -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    val sum = remember(view.rows) { view.rows.values.reduceOrNull { a, b -> a + b } }
    val since = remember(view.since) {
        if (view.since == 0L) null else {
            val start = Instant.ofEpochMilli(view.since).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            "自 $start 起"
        }
    }
    OverviewSection("连接统计", trailing = if (since == null) null else ({
        TextButton({ confirming = true }) { Text("清空") }
    })) {
        if (error != null) Hint(error)
        if (sum == null) {
            StatisticRow(0, 1, "暂无连接统计数据", since)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                StatisticRow(0, 2, "总流量", sum.transfers(), bytes(sum.total))
                StatisticRow(1, 2, "连接数", since, sum.count.toString())
            }
            SortBar("${view.dimension.label} · ${view.rows.size} 项", sort, descending, onSort)
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false }, title = { Text("清空连接统计？") },
        text = { Text("清除本机已结束连接的全部分组统计。活动连接仍计入当前数据，不会断开连接。") },
        confirmButton = { TextButton({ confirming = false; clearHistory() }) { Text("确认清空") } },
        dismissButton = { TextButton({ confirming = false }) { Text("取消") } },
    )
}

@Composable
private fun SortBar(title: String, sort: HistorySort, descending: Boolean, onSort: (HistorySort) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f).padding(top = 8.dp))
        Box {
            TextButton({ expanded = true }) {
                Glyph(R.drawable.ic_sort, "排序方式", size = 18.dp)
                Spacer(Modifier.width(6.dp))
                Text(sort.label)
            }
            ChoiceMenu(expanded, { expanded = false }, HistorySort.entries, sort, HistorySort::label, onSort)
        }
        ActionIcon(if (descending) R.drawable.ic_down else R.drawable.ic_up,
            if (descending) "切换为升序" else "切换为降序") { onSort(sort) }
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
        StatisticRow(index, count, entry.key, row.transfers(), total, connections)
    }
}

@Composable
private fun StatisticRow(
    index: Int, count: Int, title: String, detail: String?, value: String? = null, caption: String? = null,
) {
    ListItem(
        modifier = Modifier.fillMaxWidth().clip(rowShapes(index, count).shape),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
        headlineContent = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = detail?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
        trailingContent = value?.let { amount ->
            {
                Column(horizontalAlignment = Alignment.End) {
                    Text(amount, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    if (caption != null) Hint(caption)
                }
            }
        },
    )
}
