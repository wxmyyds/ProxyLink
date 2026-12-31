@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import android.content.ClipData
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wxmyyds.proxylink.ConnectionField.*
import kotlinx.coroutines.launch

@Composable
internal fun ConnectionsPage(state: Dashboard, browser: ConnectionBrowser, actions: DashboardActions, active: Boolean) {
    val snapshot = browser.frozen ?: state.connections
    val options = browser.options
    val tab = browser.tab
    val scroll = browser.scroll
    var settings by remember(browser, active) { mutableStateOf(false) }
    var selected by remember(browser, active) { mutableStateOf<ConnectionRow?>(null) }
    var closing by remember(browser, active) { mutableStateOf(emptySet<String>()) }
    val data = remember(snapshot, tab) {
        when (tab) {
            ConnectionTab.LIVE -> snapshot.active
            ConnectionTab.CLOSED -> snapshot.closed
            ConnectionTab.ALL -> snapshot.active + snapshot.closed
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val table = options.layout == ConnectionLayout.TABLE ||
            (options.layout == ConnectionLayout.AUTO && maxWidth >= 736.dp)
        val filter = remember(browser.query, browser.source, options, table) {
            ConnectionFilter(browser.query, browser.source, options, table)
        }
        val rows = remember(data, snapshot.time, filter) { filter.rows(data, snapshot.time) }
        val live = remember(state.connections.active) { state.connections.active.associateBy { it.id } }
        fun canClose(row: ConnectionRow) = row.ended == null && live[row.id]?.item?.start == row.item.start
        val targets = rows.filter(::canClose)
        val groups = remember(rows, options.group) {
            options.group?.let { field -> rows.groupBy { it.value(field, snapshot.time) } }
        }
        val horizontal = rememberScrollState()
        val clipboard = rememberSensitiveClipboard()
        val scope = rememberCoroutineScope()
        val copy: (String) -> Unit = { value ->
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("ProxyLink", value))) }
        }
        val canWrite = active && !state.busy && !filter.invalid && state.resourcesError == null
        Column {
            ConnectedOptions(ConnectionTab.entries.map { it.label }, tab.ordinal) {
                browser.tab = ConnectionTab.entries[it]
                browser.expanded = emptySet()
                scroll.requestScrollToItem(0)
            }
            Spacer(Modifier.height(6.dp))
            SearchField(browser.query, "搜索连接") {
                browser.query = it.take(256)
                scroll.requestScrollToItem(0)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val frozen = browser.frozen != null
                val summary = if (rows.size == data.size) "${rows.size} 条" else "${rows.size}/${data.size} 条"
                Text(if (frozen) "已暂停 · $summary" else summary, Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (groups != null && groups.isNotEmpty()) {
                    val all = browser.expanded.containsAll(groups.keys)
                    ActionIcon(if (all) R.drawable.ic_up else R.drawable.ic_down,
                        if (all) "收起全部分组" else "展开全部分组") {
                        browser.expanded = if (all) emptySet() else groups.keys.toSet()
                    }
                }
                ActionIcon(R.drawable.ic_filter, "筛选和显示", tonal = browser.source != null || options.hide) { settings = true }
                ActionIcon(if (frozen) R.drawable.ic_play else R.drawable.ic_pause,
                    if (frozen) "继续显示连接" else "暂停显示连接", enabled = frozen || snapshot.time != 0L) {
                    browser.frozen = if (frozen) null else snapshot
                }
                ActionIcon(R.drawable.ic_close, "断开筛选结果", enabled = canWrite && targets.isNotEmpty()) {
                    closing = targets.mapTo(mutableSetOf()) { it.id }
                }
            }
            if (filter.invalid) Hint("正则表达式无效，已忽略无效条件")
            if (browser.source != null || options.hide) {
                Hint(listOfNotNull(browser.source?.ifEmpty { "内部连接" }, if (options.hide) "已启用快速隐藏" else null).joinToString(" · "))
            }
            state.resourcesError?.let { error ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { actions.trackConnections(true) }) { Text("重连") }
                }
            }
            if (rows.isEmpty()) {
                EmptyState(R.drawable.ic_connections, when {
                    data.isNotEmpty() -> "没有匹配的连接"
                    state.resourcesError != null -> "连接流已中断"
                    snapshot.time == 0L -> "等待连接数据"
                    tab == ConnectionTab.CLOSED -> "暂无已关闭连接"
                    else -> "暂无活动连接"
                })
            } else {
                // One horizontal scroll container keeps the header and all visible rows aligned.
                val tableWidth = 48.dp + options.columns.sumOf { it.columnWidth }.dp
                val content = if (table) Modifier.horizontalScroll(horizontal).width(maxOf(this@BoxWithConstraints.maxWidth, tableWidth))
                    else Modifier.fillMaxWidth()
                Column(content.weight(1f)) {
                    if (table) ConnectionTableHeader(options, browser::update)
                    LazyColumn(Modifier.fillMaxSize().testTag("connections"), state = scroll,
                        contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(RowGap)) {
                        fun androidx.compose.foundation.lazy.LazyListScope.section(records: List<ConnectionRow>) {
                            itemsIndexed(records, contentType = { _, _ -> "connection" }) { index, row ->
                                ConnectionItem(row, index, records.size, snapshot.time, table, options, filter,
                                    enabled = canWrite && canClose(row), copy = copy,
                                    open = { selected = row }, close = { closing = setOf(row.id) })
                            }
                        }
                        if (groups == null) section(rows) else groups.forEach { (name, records) ->
                            val open = name in browser.expanded
                            item {
                                SegmentedRow(name, 0, 1, onClick = {
                                    browser.expanded = if (open) browser.expanded - name else browser.expanded + name
                                }, supporting = { Text("${options.group?.label} · ${records.size} 条") },
                                    trailing = { Glyph(if (open) R.drawable.ic_up else R.drawable.ic_down) })
                            }
                            if (open) section(records)
                        }
                    }
                }
            }
        }
        if (settings) ConnectionSettings(browser, data, table) { settings = false }
        selected?.let { original ->
            val current = (snapshot.active + snapshot.closed).find { it.id == original.id && it.item.start == original.item.start }
            ConnectionDetail(current ?: original, snapshot.time, state, actions, clipboard) { selected = null }
        }
        if (closing.isNotEmpty()) AlertDialog(onDismissRequest = { closing = emptySet() },
            title = { Text("断开 ${closing.size} 条连接？") },
            text = { Text("只对确认列表中仍活动的连接提交请求，可能中断正在使用的服务。") },
            confirmButton = { TextButton(enabled = canWrite, onClick = {
                val ids = closing
                closing = emptySet()
                actions.closeConnections(state.session, ids)
            }) { Text("确认断开") } },
            dismissButton = { TextButton(onClick = { closing = emptySet() }) { Text("取消") } })
    }
}

private val ConnectionField.columnWidth get() = when (this) {
    HOST, SNIFF, CHAIN, RULE, REMOTE, DESTINATION, SOURCE -> 204
    else -> 120
}

@Composable
private fun ConnectionTableHeader(options: ConnectionOptions, update: (ConnectionOptions) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(48.dp))
        options.columns.forEach { field ->
            val order = if (options.sort != field) "" else if (options.descending) " ↓" else " ↑"
            Text(field.label + order, Modifier.width(field.columnWidth.dp).clickable { update(options.sortBy(field)) }
                .padding(horizontal = 8.dp, vertical = 14.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ConnectionItem(row: ConnectionRow, index: Int, count: Int, time: Long, table: Boolean,
                           options: ConnectionOptions, filter: ConnectionFilter, enabled: Boolean,
                           copy: (String) -> Unit, open: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ended = row.ended != null
    val highlight = SpanStyle(colors.onPrimaryContainer, background = colors.primaryContainer)
    val spacing = if (options.compact) 4.dp else 12.dp
    @Composable fun cell(field: ConnectionField, modifier: Modifier) {
        val raw = row.value(field, time)
        val value = if (field == CHAIN && row.chains.isNotEmpty()) {
            val hops = if (options.fullChain || row.chains.size < 3) row.chains else listOf(row.chains.first(), row.chains.last())
            if (options.reverse) hops.asReversed().joinToString(" → ") else hops.joinToString(" ← ")
        } else raw
        val title = field == options.cards.first() && !table
        val prefix = if (table) "" else when (field) {
            DOWN_RATE, DOWNLOAD -> "↓ "
            UP_RATE, UPLOAD -> "↑ "
            else -> ""
        }
        Text(buildAnnotatedString {
            append(prefix); append(value)
            filter.highlights(value) { start, end -> addStyle(highlight, start + prefix.length, end + prefix.length) }
        }, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (title) colors.onSurface else colors.onSurfaceVariant,
            style = if (title) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall)
    }
    val closeButton: @Composable () -> Unit = {
        if (!ended) ActionIcon(R.drawable.ic_close, "断开 ${row.value(HOST, time)}", enabled = enabled, onClick = close)
        else Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
            Text("已关闭", style = MaterialTheme.typography.labelSmall)
        }
    }
    Surface(Modifier.fillMaxWidth().alpha(if (ended) .65f else 1f).clip(rowShapes(index, count).shape)
        .clickable(onClick = open), color = colors.surfaceBright) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (table) {
                closeButton()
                options.columns.forEach { field ->
                    val value = row.value(field, time)
                    cell(field, Modifier.width(field.columnWidth.dp).combinedClickable(onClick = open,
                        onLongClick = if (value == "—") null else ({ copy(value) }))
                        .padding(horizontal = 8.dp, vertical = spacing))
                }
            } else {
                Column(Modifier.weight(1f).padding(start = 16.dp, top = spacing, bottom = spacing),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val fields = options.cards
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        cell(fields.first(), Modifier.weight(1f))
                        if (fields.size > 1) cell(fields[1], Modifier.fillMaxWidth(.38f).wrapContentWidth(Alignment.End))
                    }
                    fields.drop(2).chunked(3).forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            line.forEach { field -> cell(field, Modifier.weight(if (field == CHAIN) 1.6f else 1f)) }
                        }
                    }
                }
                closeButton()
            }
        }
    }
}
