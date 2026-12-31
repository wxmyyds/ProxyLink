@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import android.content.ClipData
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")
private enum class LogFilter(val label: String) {
    ALL("全部"), INFO("信息"), WARNING("警告"), ERROR("错误");

    fun includes(level: String) = when (this) {
        ALL -> true
        INFO -> level == "INFO"
        WARNING -> level == "WARN" || level == "WARNING"
        ERROR -> level == "FATAL" || level == "ERROR" || level == "PANIC"
    }
}

private class LogLine(val key: String, val time: String, val level: String, val message: String) {
    fun plainText() = "$time [$level] $message"
}

// The backend can emit identical records in the same millisecond. Count from the oldest
// first so an arrival at the top doesn't change the keys of the rows being read.
private fun List<LogEntry>.lines(filter: LogFilter, query: String): List<LogLine> {
    val clock = clock.withZone(ZoneId.systemDefault())
    val occurrences = mutableMapOf<Long, Int>()
    return mapNotNull { entry ->
        val level = entry.level.uppercase()
        if (!filter.includes(level)) return@mapNotNull null
        val time = clock.format(Instant.ofEpochMilli(entry.received))
        if (query.isNotEmpty() && !level.contains(query, ignoreCase = true) && !time.contains(query) &&
            !entry.message.contains(query, ignoreCase = true)) return@mapNotNull null
        val sequence = occurrences[entry.received] ?: 0
        occurrences[entry.received] = sequence + 1
        LogLine("${entry.received}:$sequence", time, level, entry.message)
    }.asReversed()
}

@Composable
internal fun LogsPage(state: Dashboard, actions: DashboardActions, scroll: LazyListState,
                      paused: Boolean, togglePause: () -> Unit) {
    key(state.session) {
        LogViewer(state.logs, state.logError, scroll, paused, togglePause,
            reconnect = { actions.observe(Feed.LOGS) }, clear = actions::clearLogs)
    }
}

@Composable
internal fun LogViewer(
    logs: List<LogEntry>, error: String?, scroll: LazyListState, paused: Boolean,
    togglePause: () -> Unit, reconnect: () -> Unit, clear: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(LogFilter.ALL) }
    // Only freeze what is shown. Selection handles must not move as live entries arrive.
    // Never save the snapshot, search terms, or formatted text into a saved-state Bundle.
    var snapshot by remember { mutableStateOf<List<LogEntry>?>(null) }
    val source = snapshot ?: logs
    val needle = query.trim()
    val results = remember(source, filter, needle) { source.lines(filter, needle) }
    val text = remember(results) { results.joinToString("\n", transform = LogLine::plainText) }
    // The filter header can be disposed while the document picker is open.
    val export = rememberLogExport(text)
    val focus = LocalFocusManager.current
    val clipboard = rememberSensitiveClipboard()
    val scope = rememberCoroutineScope()
    val copy: (String) -> Unit = { value ->
        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("ProxyLink", value))) }
    }
    val awayFromTop by remember(scroll) { derivedStateOf { scroll.canScrollBackward } }
    fun resetPosition() {
        focus.clearFocus()
        scroll.requestScrollToItem(0)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LogToolbar(paused, error != null, results.size, source.size, snapshot != null,
            togglePause, reconnect, jump = if (awayFromTop) ::resetPosition else null,
            clear = {
                snapshot = null
                clear()
                resetPosition()
            })
        LazyColumn(Modifier.fillMaxSize().testTag("logs"), state = scroll,
            contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(RowGap)) {
            // At the top this stable header follows the stream. Farther down, the first
            // visible log key keeps the reading position without cancelling a drag or fling.
            item("filters") {
                Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!paused && error != null) Text(error, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium)
                    SearchField(query, "搜索正文、级别或时间") {
                        query = it
                        scroll.requestScrollToItem(0)
                    }
                    ConnectedOptions(LogFilter.entries.map { it.label }, filter.ordinal) {
                        filter = LogFilter.entries[it]
                        resetPosition()
                    }
                    LogViewOptions(snapshot != null, source.isNotEmpty(), text, copy, export) { raw ->
                        snapshot = if (raw) logs else null
                        resetPosition()
                    }
                }
            }
            when {
                results.isEmpty() -> item("empty") {
                    EmptyState(R.drawable.ic_article, when {
                        source.isNotEmpty() -> "没有匹配的日志"
                        paused -> "继续后接收新日志"
                        error != null -> "请重新连接日志流"
                        else -> "等待日志"
                    })
                }
                snapshot != null -> item("raw") {
                    // A lazy item per line prevents selection across offscreen records.
                    CompositionLocalProvider(LocalClipboard provides clipboard) {
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceBright) {
                            SelectionContainer(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text(text, Modifier.testTag("raw-logs"), fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                else -> itemsIndexed(results, key = { _, line -> line.key }, contentType = { _, _ -> "log" }) { i, line ->
                    LogRow(line, i, results.size, needle, copy)
                }
            }
        }
    }
}

@Composable
private fun LogToolbar(
    paused: Boolean, interrupted: Boolean, count: Int, total: Int, snapshot: Boolean,
    togglePause: () -> Unit, reconnect: () -> Unit, jump: (() -> Unit)?, clear: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val status = when {
        paused -> "已暂停"
        interrupted -> "已中断"
        snapshot -> "快照"
        else -> "实时"
    }
    val amount = if (count == total) "$count 条" else "$count/$total"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Dot(when {
            paused -> colors.outline
            interrupted -> colors.error
            else -> colors.primary
        })
        Spacer(Modifier.width(8.dp))
        SectionTitle("$status · $amount", Modifier.weight(1f).padding(top = 8.dp), inset = 0.dp)
        if (jump != null) ActionIcon(R.drawable.ic_up, "回到顶部", onClick = jump)
        ActionIcon(R.drawable.ic_clear, "清空日志", enabled = total > 0, onClick = clear)
        when {
            paused -> ActionIcon(R.drawable.ic_play, "继续日志", tonal = true, onClick = togglePause)
            interrupted -> ActionIcon(R.drawable.ic_refresh, "重连日志", tonal = true, onClick = reconnect)
            else -> ActionIcon(R.drawable.ic_pause, "暂停日志", tonal = true, onClick = togglePause)
        }
    }
}

@Composable
private fun LogViewOptions(
    raw: Boolean, enabled: Boolean, text: String, copy: (String) -> Unit, export: (() -> Unit)?, change: (Boolean) -> Unit,
) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).width(IntrinsicSize.Max).clip(MaterialTheme.shapes.large)
            .toggleable(raw, enabled = enabled, role = Role.Switch, onValueChange = change)
            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = raw, onCheckedChange = null, enabled = enabled)
            Text("原始视图", style = MaterialTheme.typography.labelLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { copy(text) }, enabled = text.isNotEmpty()) { Text("复制筛选结果") }
            ActionIcon(R.drawable.ic_save, "导出日志", enabled = export != null) { export?.invoke() }
        }
    }
}

@Composable
private fun LogRow(line: LogLine, index: Int, count: Int, needle: String, copy: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val onCopy by rememberUpdatedState {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        copy(line.plainText())
    }
    val tint = when {
        LogFilter.ERROR.includes(line.level) -> colors.error
        LogFilter.WARNING.includes(line.level) ->
            if (colors.surface.luminance() < .5f) Color(0xFFFFCA80) else Color(0xFF895000)
        else -> colors.primary
    }
    ListItem(
        modifier = Modifier.fillMaxWidth().clip(rowShapes(index, count).shape)
            .pointerInput(line.key) { detectTapGestures(onLongPress = { onCopy() }) }
            .semantics { onLongClick("复制这条日志") { onCopy(); true } },
        colors = ListItemDefaults.colors(containerColor = colors.surfaceBright),
        overlineContent = {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(highlight(line.level, needle), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold, color = tint)
                Text(highlight(line.time, needle), style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
            }
        },
        headlineContent = { Text(highlight(line.message, needle), style = MaterialTheme.typography.bodyMedium) },
    )
}

@Composable
private fun highlight(value: String, query: String) = buildAnnotatedString {
    append(value)
    if (query.isNotEmpty()) {
        val style = SpanStyle(MaterialTheme.colorScheme.onPrimaryContainer,
            background = MaterialTheme.colorScheme.primaryContainer)
        var start = value.indexOf(query, ignoreCase = true)
        while (start >= 0) {
            addStyle(style, start, start + query.length)
            start = value.indexOf(query, start + query.length, ignoreCase = true)
        }
    }
}
