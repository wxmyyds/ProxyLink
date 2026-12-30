@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val clock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

private fun LogEntry.severity() = when (level.lowercase()) {
    "fatal", "error", "panic" -> 2
    "warn", "warning" -> 1
    else -> 0
}

@Composable
internal fun LogsPage(state: Dashboard, actions: DashboardActions, scroll: LazyListState,
                      paused: Boolean, togglePause: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val needle = query.trim()
    val results = remember(state.logs, filter, needle) {
        state.logs.asReversed().filter { entry ->
            (filter == 0 || entry.severity() == filter) && (entry.level.contains(needle, true) ||
                entry.message.contains(needle, true) || clock.format(Instant.ofEpochMilli(entry.received)).contains(needle))
        }
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(when {
                paused -> colors.outline
                state.logError != null -> colors.error
                else -> colors.primary
            })
            Spacer(Modifier.width(8.dp))
            SectionTitle(when {
                paused -> "已暂停"
                state.logError != null -> "日志流中断"
                else -> "实时日志"
            } + " · ${results.size}", Modifier.weight(1f).padding(top = 8.dp), inset = 0.dp)
            ActionIcon(R.drawable.ic_refresh, "重连日志", enabled = !paused) { actions.observe(Feed.LOGS) }
            ActionIcon(R.drawable.ic_clear, "清空日志", enabled = state.logs.isNotEmpty(), onClick = actions::clearLogs)
            ActionIcon(if (paused) R.drawable.ic_play else R.drawable.ic_pause,
                if (paused) "继续日志" else "暂停日志", tonal = true, onClick = togglePause)
        }
        if (state.logError != null && !paused) Text(state.logError, Modifier.padding(8.dp),
            color = colors.error, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(6.dp))
        SearchField(query, "搜索日志、级别或时间") {
            query = it
            scroll.requestScrollToItem(0)
        }
        Spacer(Modifier.height(6.dp))
        ConnectedOptions(listOf("全部", "警告", "错误"), filter) {
            filter = it
            scroll.requestScrollToItem(0)
        }
        if (results.isEmpty()) EmptyState(R.drawable.ic_article, when {
            state.logs.isNotEmpty() -> "没有匹配的日志"
            paused -> "继续后接收新日志"
            state.logError != null -> "请重新连接日志流"
            else -> "等待日志"
        })
        LazyColumn(state = scroll, contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap)) {
            itemsIndexed(results) { index, entry ->
                Surface(Modifier.fillMaxWidth(), shape = rowShapes(index, results.size).shape,
                    color = colors.surfaceBright) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val tint = when (entry.severity()) {
                                2 -> colors.error
                                1 -> if (colors.surface.luminance() < .5f) Color(0xFFFFCA80) else Color(0xFF895000)
                                else -> colors.tertiary
                            }
                            Text(entry.level.uppercase(), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold, color = tint)
                            Text(clock.format(Instant.ofEpochMilli(entry.received)), fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                        Text(buildAnnotatedString {
                            var start = 0
                            while (needle.isNotEmpty()) {
                                val i = entry.message.indexOf(needle, start, ignoreCase = true)
                                if (i < 0) break
                                append(entry.message.substring(start, i))
                                start = i + needle.length
                                withStyle(SpanStyle(colors.onPrimaryContainer, background = colors.primaryContainer)) {
                                    append(entry.message.substring(i, start))
                                }
                            }
                            append(entry.message.substring(start))
                        }, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
