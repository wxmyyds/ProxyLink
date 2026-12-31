@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.wxmyyds.proxylink.ConnectionField.*

@Composable
internal fun ConnectionSettings(browser: ConnectionBrowser, data: List<ConnectionRow>, table: Boolean, dismiss: () -> Unit) {
    val options = browser.options
    val update = browser::update
    // Don't change the entries under an open menu as the next snapshot arrives.
    val sources = remember { listOf(null) + (data.map { it.item.source } + listOfNotNull(browser.source))
        .distinct().sortedWith(compareBy({ it.contains(':') }, { it.split('.').joinToString(".") { n -> n.padStart(3, '0') } })) }
    val groupFields = listOf(null) + ConnectionField.entries.filterNot { it.numeric && it != SOURCE_PORT }
    val useTable = when (options.layout) {
        ConnectionLayout.AUTO -> table
        ConnectionLayout.TABLE -> true
        ConnectionLayout.CARDS -> false
    }
    val fields = options.fields(useTable)
    fun changeFields(next: List<ConnectionField>) {
        update(if (useTable) options.copy(columns = next) else options.copy(cards = next))
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap)) {
            item { SectionTitle("筛选和显示") }
            item {
                ChoiceRow("来源", 0, 5, sources, browser.source, { it?.ifEmpty { "内部连接" } ?: "全部来源" }) {
                    browser.source = it
                    browser.scroll.requestScrollToItem(0)
                }
            }
            item { ChoiceRow("布局", 1, 5, ConnectionLayout.entries, options.layout, ConnectionLayout::label) {
                update(options.copy(layout = it))
            } }
            item { ChoiceRow("排序字段", 2, 5, ConnectionField.entries, options.sort, ConnectionField::label) {
                update(options.sortBy(it))
            } }
            item { ChoiceRow("排序方向", 3, 5, listOf(false, true), options.descending, { if (it) "降序" else "升序" }) {
                update(options.copy(descending = it))
            } }
            item { ChoiceRow("分组", 4, 5, groupFields, options.group, { it?.label ?: "不分组" }) {
                update(options.copy(group = it))
            } }
            item { SectionTitle("搜索", Modifier.padding(top = 12.dp)) }
            item { SwitchRow("搜索全部字段", 0, 3, options.searchAll, true, R.drawable.ic_search, "包含未展示的字段") {
                update(options.copy(searchAll = it))
            } }
            item { SwitchRow("正则搜索", 1, 3, options.regex, true, R.drawable.ic_filter, "空格分词，所有词都要匹配") {
                update(options.copy(regex = it))
            } }
            item { SwitchRow("快速隐藏", 2, 3, options.hide, true, R.drawable.ic_close, "排除匹配正则的连接") {
                update(options.copy(hide = it))
            } }
            if (options.hide) item {
                OutlinedTextField(options.exclude, { update(options.copy(exclude = it.take(256))) },
                    Modifier.fillMaxWidth(), singleLine = true, label = { Text("排除正则") },
                    isError = remember(options.exclude) { ConnectionFilter("", null, options, table).invalid })
            }
            item { SectionTitle(if (useTable) "表格列" else "卡片字段", Modifier.padding(top = 12.dp)) }
            item { SwitchRow("紧凑显示", 0, 3, options.compact, true, R.drawable.ic_article, "缩小行间留白") {
                update(options.copy(compact = it))
            } }
            item { SwitchRow("完整代理链", 1, 3, options.fullChain, true, R.drawable.ic_link, "显示所有中间节点") {
                update(options.copy(fullChain = it))
            } }
            item { SwitchRow("反向显示", 2, 3, options.reverse, true, R.drawable.ic_proxy, "从策略组到出站节点") {
                update(options.copy(reverse = it))
            } }
            item {
                Row {
                    TextButton({ changeFields(if (useTable) tableFields else cardFields) }) { Text("恢复默认") }
                    TextButton({ changeFields(listOf(HOST, START, CHAIN, DOWN_RATE)) }) { Text("简洁预设") }
                }
            }
            itemsIndexed(fields + ConnectionField.entries.filterNot { it in fields }, key = { _, it -> it.name }) { i, field ->
                val shown = i < fields.size
                SegmentedRow(field.label, i, ConnectionField.entries.size, onClick = {
                    if (!shown) changeFields(fields + field) else if (fields.size > 1) changeFields(fields - field)
                }, enabled = !shown || fields.size > 1,
                    leading = { Checkbox(shown, onCheckedChange = null) },
                    trailing = if (shown) ({
                        Row {
                            fun move(to: Int) = changeFields(fields.toMutableList().apply { add(to, removeAt(i)) })
                            ActionIcon(R.drawable.ic_up, "上移${field.label}", enabled = i > 0) { move(i - 1) }
                            ActionIcon(R.drawable.ic_down, "下移${field.label}", enabled = i < fields.lastIndex) { move(i + 1) }
                        }
                    }) else null)
            }
        }
    }
}

@Composable
internal fun ConnectionDetail(row: ConnectionRow, time: Long, state: Dashboard, actions: DashboardActions,
                              clipboard: Clipboard, dismiss: () -> Unit) {
    val tabs = if (row.chains.isEmpty()) listOf("详情", "数据") else listOf("详情", "数据", "代理链")
    var tab by remember(row.id, tabs.size) { mutableIntStateOf(0) }
    val path = row.chains.asReversed()
    val groups = path.mapNotNull { name -> state.groups.find { it.name == name } }
    var groupName by remember(row.id) { mutableStateOf(groups.firstOrNull()?.name) }
    val group = groups.find { it.name == groupName }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            ConnectedOptions(tabs, tab) { tab = it }
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                key(tab, groupName) {
                    LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(RowGap)) {
                        when (tab) {
                            0 -> {
                                val values = listOf("连接 ID" to row.id) + ConnectionField.entries.map {
                                    (if (it == START) "持续时间" else it.label) to row.value(it, time)
                                }.filter { it.second != "—" }
                                itemsIndexed(values) { i, (label, text) ->
                                    Surface(shape = rowShapes(i, values.size).shape, color = MaterialTheme.colorScheme.surfaceBright) {
                                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                                            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                            SelectionContainer { Text(text) }
                                        }
                                    }
                                }
                            }
                            1 -> item {
                                Hint("仅展示允许的连接字段，已省略敏感信息")
                                SelectionContainer { Text(row.json(), Modifier.padding(vertical = 12.dp),
                                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                            }
                            else -> {
                                item { Text(path.joinToString(" → "), Modifier.padding(12.dp)) }
                                if (group != null) {
                                    item { ChoiceRow("策略组", 0, 1, groups.map { it.name }, group.name, { it }) { groupName = it } }
                                    items(group.choices) { name ->
                                        NodeTile(name, state.nodes[name], group.current == name, group.manual && !state.busy,
                                            name in state.proxyTesting.pending, !state.proxyTesting.running && !state.busy,
                                            Modifier.fillMaxWidth(), { actions.choose(group, name) },
                                            { actions.testProxies(ProxyTarget.Single(name)) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
