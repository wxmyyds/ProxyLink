@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle

// The draft outlives lazy item recycling, but not a page change or a new session.
private class ControllerDraft(port: Int) {
    private val original = port.toString()
    var portText by mutableStateOf(original)
    var secret by mutableStateOf("")
    val changed get() = portText != original || secret.isNotEmpty()

    fun reset() {
        portText = original
        secret = ""
    }
}

internal enum class SettingsDetail(val title: String, val icon: Int) {
    OVERVIEW("概览", R.drawable.ic_overview), LOGS("日志", R.drawable.ic_article),
}

@Composable
internal fun SettingsPage(state: Dashboard, actions: DashboardActions, connectionOnly: Boolean,
                          active: Boolean, scroll: LazyListState, openDetail: (SettingsDetail) -> Unit,
                          connect: (Int, String) -> Unit) {
    val draft = remember(active, state.session, state.port) { ControllerDraft(state.port) }
    val focus = LocalFocusManager.current
    val cancel = { focus.clearFocus(); draft.reset() }
    BackHandler(active && draft.changed, onBack = cancel)
    var confirmation by remember(active, state.session) { mutableStateOf<Update?>(null) }
    val canUpdate = !draft.changed && state.version != null && !state.busy
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize().testTag(if (connectionOnly) "connection" else "settings"), state = scroll,
        contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 40.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (!connectionOnly) item("appearance") {
            AppearanceGroup(state.appearance, actions::setAppearance)
        }
        item("controller") {
            ControllerGroup(state, draft, actions::refresh, cancel) { port, secret ->
                cancel()
                connect(port, secret)
            }
        }
        if (!connectionOnly) {
            item("diagnostics") {
                Column {
                    SectionTitle("诊断")
                    Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                        SettingsDetail.entries.forEachIndexed { index, detail ->
                            SegmentedRow(detail.title, index, SettingsDetail.entries.size,
                                onClick = { openDetail(detail) }, enabled = active && state.version != null,
                                leading = { Glyph(detail.icon) }, trailing = { Glyph(R.drawable.ic_right) })
                        }
                    }
                }
            }
            item("updates") {
                Column {
                    SectionTitle("在线更新")
                    Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                        Update.entries.forEachIndexed { index, target ->
                            val core = target == Update.CORE
                            SegmentedRow(
                                title = if (core) "更新核心" else "更新面板", index = index, count = Update.entries.size,
                                onClick = { confirmation = target }, enabled = canUpdate,
                                leading = { Glyph(if (core) R.drawable.ic_chip else R.drawable.ic_globe) },
                                trailing = {
                                    if (state.updating == target) LoadingIndicator(Modifier.size(24.dp))
                                    else Glyph(R.drawable.ic_right)
                                },
                            )
                        }
                    }
                }
            }
            item("version") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("ProxyLink 客户端", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.labelLarge, color = colors.primary)
                }
            }
        }
    }
    val target = confirmation ?: return
    AlertDialog(
        onDismissRequest = { confirmation = null },
        title = { Text(if (target == Update.CORE) "更新并重启核心？" else "更新 Web 面板？") },
        text = { Text(if (target == Update.CORE) "更新后核心将重启，网络可能短暂中断。"
            else "更新控制器的网页资源，不影响模块 WebUI。") },
        confirmButton = {
            TextButton(onClick = { confirmation = null; actions.upgrade(target) },
                enabled = canUpdate) { Text("确认更新") }
        },
        dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } },
    )
}

@Composable
internal fun OverviewSettingsPage(state: Dashboard, actions: DashboardActions, scroll: LazyListState) {
    // Don't offer edits to placeholder preferences while the current port's archive is loading.
    if (state.historyLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        return
    }
    val history = state.history
    val canClear = state.canClearHistory
    var confirming by remember(state.session, state.port, canClear) { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("options") {
            Column {
                SectionTitle("连接统计")
                Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                    ChoiceRow("统计分组", 0, 5, Dimension.entries, history.dimension, Dimension::label) {
                        actions.configureHistory(it, history.cleanup)
                    }
                    ChoiceRow("排序方式", 1, 5, HistorySort.entries, history.sort, HistorySort::label) {
                        actions.sortHistory(it, it != HistorySort.NAME)
                    }
                    ChoiceRow("排序方向", 2, 5, listOf(false, true), history.descending,
                        label = { if (it) "降序" else "升序" }) {
                        actions.sortHistory(history.sort, it)
                    }
                    ChoiceRow("自动清理", 3, 5, Cleanup.entries, history.cleanup, Cleanup::label) {
                        actions.configureHistory(history.dimension, it)
                    }
                    SegmentedRow("清空连接统计", 4, 5, onClick = { confirming = true }, enabled = canClear,
                        trailing = { Glyph(R.drawable.ic_clear) })
                }
            }
        }
        state.historyError?.let { error -> item("error") { Hint(error) } }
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
private fun AppearanceGroup(appearance: Appearance, change: (Appearance) -> Unit) {
    val supported = supportsDynamicColor
    Column {
        SectionTitle("个性化")
        Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
            SwitchRow("动态取色", 0, 3, supported && appearance.dynamicColor, supported, R.drawable.ic_dynamic,
                if (supported) "跟随系统壁纸配色" else "需要 Android 12 或更高版本") {
                change(appearance.copy(dynamicColor = it))
            }
            ChoiceRow("调色板", 1, 3, PaletteStyle.entries, appearance.palette,
                label = { when (it) {
                    PaletteStyle.TonalSpot -> "Tonal Spot"
                    PaletteStyle.FruitSalad -> "Fruit Salad"
                    else -> it.name
                } }, leading = { Glyph(R.drawable.ic_palette) },
            ) { change(appearance.copy(palette = it)) }
            ChoiceRow("主题模式", 2, 3, ThemeMode.entries, appearance.mode, ThemeMode::label,
                leading = { Glyph(R.drawable.ic_theme) },
            ) { change(appearance.copy(mode = it)) }
        }
    }
}

@Composable
private fun ControllerGroup(state: Dashboard, draft: ControllerDraft, refresh: () -> Unit,
                            cancel: () -> Unit, connect: (Int, String) -> Unit) {
    val port = parseControllerPort(draft.portText)
    val validSecret = validControllerSecret(draft.secret)
    val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright)
    Column {
        SectionTitle("本机控制器")
        Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
            ListItem(
                modifier = Modifier.clip(rowShapes(0, 3).shape), colors = colors,
                headlineContent = { Text("$CONTROLLER_HOST:${state.port}") },
                supportingContent = {
                    Text(state.version?.let { "核心版本  $it" }
                        ?: if (state.busy) "正在连接…" else state.message.ifBlank { "未连接" })
                },
                trailingContent = {
                    if (state.busy) LoadingIndicator(Modifier.size(24.dp))
                    else FilledTonalButton(refresh, enabled = !draft.changed, shapes = ButtonDefaults.shapes()) {
                        Text(if (state.version == null) "重试" else "刷新")
                    }
                },
            )
            ListItem(
                modifier = Modifier.clip(rowShapes(1, 3).shape), colors = colors,
                headlineContent = {
                    OutlinedTextField(
                        value = draft.portText, onValueChange = { draft.portText = it },
                        modifier = Modifier.fillMaxWidth().testTag("controller-port"),
                        enabled = !state.busy, singleLine = true, isError = port == null,
                        shape = MaterialTheme.shapes.large, label = { Text("控制器端口") },
                        leadingIcon = { Glyph(R.drawable.ic_link) },
                        supportingText = if (port == null) ({ Text("请输入 1–65535 的整数端口") }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                },
            )
            ListItem(
                modifier = Modifier.clip(rowShapes(2, 3).shape), colors = colors,
                headlineContent = {
                    OutlinedTextField(
                        value = draft.secret, onValueChange = { draft.secret = it },
                        modifier = Modifier.fillMaxWidth().testTag("controller-secret"),
                        enabled = !state.busy, singleLine = true, isError = !validSecret,
                        shape = MaterialTheme.shapes.large, label = { Text("控制器密钥") },
                        leadingIcon = { Glyph(R.drawable.ic_key) },
                        supportingText = {
                            Text(if (validSecret) "未启用鉴权可留空。仅本次会话有效。" else "不能包含空格、换行或非 ASCII 字符")
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                },
            )
        }
        Row(Modifier.align(Alignment.End).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (draft.changed) TextButton(onClick = cancel) { Text("取消") }
            Button(onClick = { if (port != null) connect(port, draft.secret) }, shapes = ButtonDefaults.shapes(),
                enabled = !state.busy && port != null && validSecret) { Text("连接") }
        }
    }
}
