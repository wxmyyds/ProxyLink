package io.github.wxmyyds.proxylink

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

private val binaryUnits = listOf("B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
private val decimalUnits = listOf("B", "kB", "MB", "GB", "TB", "PB", "EB")
private val bytePrecision = MathContext(3, RoundingMode.HALF_UP)

internal fun bytes(value: Long?, binary: Boolean = false): String {
    if (value == null || value < 0) return "—"
    val units = if (binary) binaryUnits else decimalUnits
    val scale = if (binary) 1024 else 1000
    var size = value.toDouble()
    var index = 0
    while (size >= scale && index < units.lastIndex) {
        size /= scale
        index++
    }
    val number = BigDecimal.valueOf(size).round(bytePrecision).stripTrailingZeros()
    return "${number.toPlainString()} ${units[index]}"
}

@Composable
internal fun Overview(state: Dashboard, scroll: LazyListState, actions: DashboardActions) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val gutter = if (maxWidth >= 504.dp) 24.dp else 16.dp
        val wide = (maxWidth - gutter * 2) / scale >= 680.dp
        val history = state.history
        val rows by rememberRankedRows(history)
        val networkScroll = rememberScrollState()
        // Hold only traffic samples across lazy item disposal; never retain the entire dashboard.
        var paused by remember(state.session, state.traffic.isEmpty()) { mutableStateOf<List<Traffic>?>(null) }
        val network: @Composable () -> Unit = { NetworkCard(state.network, actions::network) }
        Row(Modifier.widthIn(max = if (wide) 1120.dp else 640.dp).fillMaxSize().padding(horizontal = gutter),
            horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            BoxWithConstraints(Modifier.weight(1.08f)) {
                val usable = maxWidth / scale
                LazyColumn(Modifier.fillMaxSize().testTag("overview"), state = scroll,
                    contentPadding = PaddingValues(bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(RowGap)) {
                    item("traffic") {
                        LiveTraffic(state, usable, wide, paused, { paused = it }) { actions.observe(Feed.OVERVIEW) }
                    }
                    if (!wide) item("network") {
                        Box(Modifier.padding(top = 16.dp - RowGap)) { network() }
                    }
                    item("stats") {
                        Box(Modifier.padding(top = 24.dp - RowGap)) {
                            if (state.historyLoading) Hint("正在读取连接统计…")
                            else StatisticsHeader(history, state.historyError)
                        }
                    }
                    // A live ranking follows the visible position rather than a changing group name.
                    items(history.rows.size, contentType = { "statistic" }) { index ->
                        StatisticsDetail(index, history.rows.size, rows[index], compact = usable < 328.dp)
                    }
                }
            }
            if (wide) Box(Modifier.weight(1f).verticalScroll(networkScroll).padding(bottom = 32.dp)) {
                network()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OverviewSettingsAction(state: Dashboard, actions: DashboardActions, active: Boolean) {
    var open by remember(active, state.session, state.backend) { mutableStateOf(false) }
    val ready = active && !state.historyLoading
    ActionIcon(R.drawable.ic_tune, "概览设置", enabled = ready) { open = true }
    if (!open || !ready) return

    val history = state.history
    val canClear = state.canClearHistory
    var confirming by remember(canClear) { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = { open = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().testTag("overview-settings").verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            SectionTitle("连接统计")
            Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                ChoiceRow("统计分组", 0, 5, Dimension.entries, history.dimension, Dimension::label,
                    supporting = { Text("按来源、目标等汇总连接") }) {
                    actions.configureHistory(it, history.cleanup)
                }
                ChoiceRow("排序方式", 1, 5, HistorySort.entries, history.sort, HistorySort::label,
                    supporting = { Text("按名称、流量或连接数排列") }) {
                    actions.sortHistory(it, it != HistorySort.NAME)
                }
                ChoiceRow("排序方向", 2, 5, listOf(false, true), history.descending,
                    label = { if (it) "降序" else "升序" }, supporting = { Text("升序从小到大，降序相反") }) {
                    actions.sortHistory(history.sort, it)
                }
                ChoiceRow("自动清理", 3, 5, Cleanup.entries, history.cleanup, Cleanup::label,
                    supporting = { Text("定期清除已结束的连接统计") }) {
                    actions.configureHistory(history.dimension, it)
                }
                SegmentedRow("清空连接统计", 4, 5, onClick = { confirming = true }, enabled = canClear,
                    supporting = { Text("保留活动连接，不中断网络") }, trailing = { Glyph(R.drawable.ic_clear) })
            }
            state.historyError?.let { error ->
                Spacer(Modifier.height(8.dp))
                Hint(error)
            }
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false }, title = { Text("清空连接统计？") },
        text = { Text("清除本机已结束连接的全部分组统计。活动连接仍计入当前数据，不会断开连接。") },
        confirmButton = {
            TextButton(onClick = { confirming = false; actions.clearHistory() }, enabled = canClear) { Text("确认清空") }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } },
    )
}

@Composable
internal fun OverviewSection(
    title: String, trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (trailing == null) SectionTitle(title)
        else Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(title, Modifier.weight(1f).padding(top = 8.dp))
            trailing()
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text = text, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
}
