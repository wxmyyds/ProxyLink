@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.wxmyyds.proxylink.ConnectionField.*

@Composable
internal fun ConnectionsPage(state: Dashboard, browser: ConnectionBrowser, actions: DashboardActions,
                             bar: TopAppBarState, active: Boolean, openGroup: (Group) -> Unit) {
    val snapshot = browser.frozen ?: state.connections
    val options = browser.options
    val tab = browser.tab
    val scroll = browser.scroll
    var settings by remember(browser, active) { mutableStateOf(false) }
    var selected by remember(browser, active) { mutableStateOf<ConnectionRow?>(null) }
    var closing by remember(browser, active) { mutableStateOf(emptySet<ConnectionTarget>()) }
    val data = remember(snapshot, tab) {
        when (tab) {
            ConnectionTab.LIVE -> snapshot.active
            ConnectionTab.CLOSED -> snapshot.closed
            ConnectionTab.ALL -> snapshot.active + snapshot.closed
        }
    }
    val filter = remember(browser.query, browser.source, options) {
        ConnectionFilter(browser.query, browser.source, options)
    }
    val filterTime = if (tab == ConnectionTab.CLOSED) 0L else snapshot.time
    val rows = remember(data, filterTime, filter) { filter.rows(data, filterTime) }
    val live = state.connections.liveTargets
    fun canClose(row: ConnectionRow) = row.target in live
    val pending = closing.intersect(live)
    // Display direction must not change the group key or collapse an expanded chain.
    val groups = remember(rows, options.group) {
        options.group?.let { field -> rows.groupBy { it.value(field, snapshot.time) } }
    }
    val names = remember(groups) { groups?.keys?.toList().orEmpty() }
    val sections = remember(names, browser.expanded) { groupHeaderSections(names, browser.expanded) }
    val canWrite = active && !state.busy && !filter.invalid && state.resourcesError == null
    val frozen = browser.frozen != null
    val commands = buildList {
        add(StreamAction("筛选和显示", R.drawable.ic_filter) { settings = true })
        if (!groups.isNullOrEmpty()) {
            val all = browser.expanded.containsAll(groups.keys)
            add(StreamAction(if (all) "收起全部分组" else "展开全部分组",
                if (all) R.drawable.ic_up else R.drawable.ic_down) {
                browser.expanded = if (all) emptySet() else groups.keys.toSet()
            })
        }
        add(StreamAction("断开筛选结果", R.drawable.ic_close, canWrite && rows.any(::canClose)) {
            closing = rows.filter(::canClose).mapTo(mutableSetOf()) { it.target }
        })
    }
    StreamPage(
        title = Page.CONNECTIONS.title, bar = bar, active = active,
        choices = ConnectionTab.entries, selected = tab, label = ConnectionTab::label,
        choose = {
            browser.tab = it
            browser.expanded = emptySet()
            scroll.requestScrollToItem(0)
        },
        status = if (frozen) "已暂停" else "", count = rows.size, total = data.size,
        query = browser.query, placeholder = "搜索连接", search = {
            browser.query = it.take(256)
            scroll.requestScrollToItem(0)
        },
        playback = StreamAction(if (frozen) "继续显示连接" else "暂停显示连接",
            if (frozen) R.drawable.ic_play else R.drawable.ic_pause, frozen || snapshot.time != 0L) {
            browser.frozen = if (frozen) null else snapshot
        },
        menu = commands,
    ) {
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
            LazyColumn(Modifier.fillMaxSize().testTag("connections"), state = scroll,
                contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(RowGap)) {
                fun androidx.compose.foundation.lazy.LazyListScope.section(records: List<ConnectionRow>) {
                    itemsIndexed(records, key = { _, row -> row.target.rowKey }, contentType = { _, _ -> "connection" }) { index, row ->
                        ConnectionCard(row, index, records.size, snapshot.time, options, filter,
                            enabled = canWrite && canClose(row),
                            open = { selected = row }, close = { closing = setOf(row.target) })
                    }
                }
                if (groups == null) section(rows) else for (range in sections) {
                    for (index in range) {
                        val name = names[index]
                        val records = groups.getValue(name)
                        val open = name in browser.expanded
                        item(key = "group:${options.group}:$name", contentType = "header") {
                            val title = if (options.group == CHAIN) records.first().value(CHAIN, snapshot.time, options.reverse) else name
                            ExpandableGroupHeader(title, "${records.size} 条", options.group?.label.orEmpty(),
                                open, index - range.first, range.last - range.first + 1, Modifier.animateItem(),
                                onClick = {
                                    browser.expanded = if (open) browser.expanded - name else browser.expanded + name
                                })
                        }
                        if (open) section(records)
                    }
                }
            }
        }
    }
    if (settings) ConnectionSettings(browser, data) { settings = false }
    selected?.let { original ->
        val current = snapshot.active.find { it.target === original.target }
            ?: snapshot.closed.find { it.target === original.target }
        if (current != null) ConnectionDetail(current, snapshot.time, state, options.reverse, openGroup) { selected = null }
        else LaunchedEffect(original.target) { selected = null }
    }
    if (closing.isNotEmpty()) AlertDialog(onDismissRequest = { closing = emptySet() },
        title = { Text(if (pending.isEmpty()) "所选连接已失效" else "断开 ${pending.size} 条连接？") },
        text = { Text("只对确认列表中仍活动的连接提交请求，可能中断正在使用的服务。") },
        confirmButton = { TextButton(enabled = canWrite && pending.isNotEmpty(), onClick = {
            closing = emptySet()
            actions.closeConnections(state.session, pending)
        }) { Text("确认断开") } },
        dismissButton = { TextButton(onClick = { closing = emptySet() }) { Text("取消") } })
}

// Keep the user's ordering. Only adjacent, related short fields can share a line.
private fun cardLines(fields: List<ConnectionField>): List<List<ConnectionField>> = buildList {
    var index = 1
    while (index < fields.size) {
        val first = fields[index++]
        val next = fields.getOrNull(index)
        val pair = when (first) {
            START, TYPE -> next == START || next == TYPE
            DOWNLOAD, UPLOAD -> next == DOWNLOAD || next == UPLOAD
            DOWN_RATE, UP_RATE -> next == DOWN_RATE || next == UP_RATE
            else -> false
        }
        add(if (pair) listOf(first, fields[index++]) else listOf(first))
    }
}

@Composable
private fun ConnectionCard(row: ConnectionRow, index: Int, count: Int, time: Long,
                           options: ConnectionOptions, filter: ConnectionFilter, enabled: Boolean,
                           open: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val highlight = SpanStyle(colors.onPrimaryContainer, background = colors.primaryContainer)
    val fields = options.cards
    val lines = remember(fields) { cardLines(fields) }
    @Composable fun cell(field: ConnectionField, modifier: Modifier = Modifier) {
        val title = field == fields.first()
        val value = options.cardValue(row, field, time)
        val text = buildAnnotatedString {
            if (field != HOST && field != TYPE && field != START) {
                withStyle(typography.labelMedium.toSpanStyle().copy(color = colors.onSurfaceVariant)) {
                    append(field.label)
                    append("  ")
                }
            }
            val offset = length
            append(value)
            filter.highlights(value) { start, end -> addStyle(highlight, offset + start, offset + end) }
        }
        Text(text, modifier, color = when {
            title -> colors.onSurface
            field == CHAIN -> colors.primary
            field == START || field == TYPE -> colors.onSurfaceVariant
            else -> colors.onSurface
        }, style = when {
            title -> typography.titleMedium
            field == START || field == TYPE -> typography.bodySmall
            else -> typography.bodyMedium
        })
    }
    Card(Modifier.fillMaxWidth(), shape = rowShapes(index, count).shape,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceBright)) {
        // Sibling targets: a tap on the disconnect action must never open the detail sheet.
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).clickable(onClickLabel = "查看连接详情", onClick = open)
                .heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                cell(fields.first())
                for (line in lines) {
                    if (line.size == 1) cell(line.first())
                    else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (field in line) {
                            // Measure the whole label + value before deciding if the pair fits.
                            val width = if (field == TYPE || field == START) Modifier
                                else Modifier.weight(1f).width(IntrinsicSize.Max)
                            cell(field, width.alignByBaseline())
                        }
                    }
                }
            }
            if (row.ended == null) {
                ActionIcon(R.drawable.ic_close, "断开 ${row.value(HOST, time)}", enabled = enabled, onClick = close)
            } else {
                Text("已关闭", Modifier.padding(top = 16.dp, end = 12.dp),
                    color = colors.onSurfaceVariant, style = typography.labelMedium)
            }
        }
    }
}
