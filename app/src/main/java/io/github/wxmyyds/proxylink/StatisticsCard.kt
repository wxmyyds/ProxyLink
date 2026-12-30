package io.github.wxmyyds.proxylink

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun StatisticsCard(view: HistoryView, error: String?, actions: DashboardActions) {
    var confirming by remember { mutableStateOf(false) }
    val group = view.dimension
    val interval = view.cleanup
    val sum = remember(view.rows) { view.rows.values.reduceOrNull { a, b -> a + b } }
    OverviewCard("连接统计", R.drawable.ic_stats, trailing = {
        TextButton({ confirming = true }, enabled = view.since != 0L) { Text("清空") }
    }) {
        if (error != null) Hint(error)
        Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
            ChoiceRow("统计分组", 0, 2, Dimension.entries, group, Dimension::label) {
                actions.configureHistory(it, interval)
            }
            ChoiceRow("自动清理", 1, 2, Cleanup.entries, interval, Cleanup::label) {
                actions.configureHistory(group, it)
            }
        }
        if (view.since != 0L) {
            val start = remember(view.since) { Instant.ofEpochMilli(view.since).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }
            Hint("自 $start 起")
        }
        if (sum == null) Hint("暂无连接统计数据") else {
            val figures = listOf(group.label to view.rows.size.toString(), "总流量" to bytes(sum.total),
                "下载" to bytes(sum.down), "上传" to bytes(sum.up), "连接数" to sum.count.toString())
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 540.dp
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (chunk in figures.chunked(if (wide) 5 else 2)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((label, value) in chunk) Surface(Modifier.weight(1f),
                                shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                                Column(Modifier.padding(12.dp)) {
                                    Hint(label)
                                    Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            StatisticsTable(view)
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false }, title = { Text("清空连接统计？") },
        text = { Text("清除本机已结束连接的全部分组统计。活动连接仍计入当前数据，不会断开连接。") },
        confirmButton = { TextButton({ confirming = false; actions.clearHistory() }) { Text("确认清空") } },
        dismissButton = { TextButton({ confirming = false }) { Text("取消") } },
    )
}

@Composable
private fun StatisticsTable(view: HistoryView) {
    var sort by rememberSaveable { mutableIntStateOf(1) }
    var descending by rememberSaveable { mutableStateOf(true) }
    val entries = remember(view.rows, sort, descending) {
        val comparator: Comparator<Map.Entry<String, Totals>> = when (sort) {
            0 -> compareBy { it.key }
            1 -> compareBy { it.value.down }
            2 -> compareBy { it.value.up }
            3 -> compareBy { it.value.total }
            else -> compareBy { it.value.count }
        }
        view.rows.entries.sortedWith(if (descending) comparator.reversed() else comparator)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(maxWidth, 475.dp)
        Column(Modifier.horizontalScroll(rememberScrollState()).width(width)) {
            Row {
                listOf(view.dimension.label, "下载", "上传", "总流量", "连接数").forEachIndexed { index, label ->
                    val arrow = if (sort != index) "" else if (descending) " ↓" else " ↑"
                    Text(label + arrow, Modifier.weight(if (index == 0) 2f else 1f).clickable(role = Role.Button) {
                        descending = if (sort == index) !descending else index != 0
                        sort = index
                    }.heightIn(min = 48.dp).wrapContentHeight(), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
            HorizontalDivider()
            key(view.dimension, sort, descending) {
                LazyColumn(Modifier.heightIn(max = 330.dp)) {
                    items(entries, key = { it.key }) { (name, row) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(name, Modifier.weight(2f).padding(end = 6.dp), maxLines = 2,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            for (text in listOf(bytes(row.down), bytes(row.up), bytes(row.total), row.count.toString())) {
                                Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
