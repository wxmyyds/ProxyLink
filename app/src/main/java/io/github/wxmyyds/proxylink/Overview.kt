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

internal fun bytes(value: Long?, binary: Boolean = false): String {
    if (value == null || value < 0) return "—"
    val units = if (binary) listOf("B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
        else listOf("B", "kB", "MB", "GB", "TB", "PB", "EB")
    val scale = if (binary) 1024 else 1000
    var size = value.toDouble()
    var index = 0
    while (size >= scale && index < units.lastIndex) {
        size /= scale
        index++
    }
    val number = BigDecimal.valueOf(size).round(MathContext(3, RoundingMode.HALF_UP)).stripTrailingZeros()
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
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(modifier = modifier, text = text, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
}
