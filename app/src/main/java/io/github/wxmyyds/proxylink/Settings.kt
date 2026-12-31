@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

internal enum class SettingsDetail(val title: String, val icon: Int, private val needsConnection: Boolean = true) {
    CONTROLLER("本机控制器", R.drawable.ic_link, needsConnection = false),
    UPDATES("在线更新", R.drawable.ic_cloud_download),
    COLORS("界面配色", R.drawable.ic_palette, needsConnection = false),
    OVERVIEW("概览", R.drawable.ic_overview),
    LOGS("日志", R.drawable.ic_article),
    ABOUT("关于", R.drawable.ic_info, needsConnection = false);

    fun available(state: Dashboard) = !needsConnection || state.version != null
}

private val settingsPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 40.dp)

@Composable
internal fun SettingsPage(state: Dashboard, actions: DashboardActions, scroll: LazyListState,
                          openDetail: (SettingsDetail) -> Unit) {
    val appearance = state.appearance
    LazyColumn(Modifier.fillMaxSize().testTag("settings"), state = scroll, contentPadding = settingsPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item("core") {
            SettingsGroup("核心") {
                DetailRow(SettingsDetail.CONTROLLER, 0, 2, state, openDetail)
                DetailRow(SettingsDetail.UPDATES, 1, 2, state, openDetail)
            }
        }
        item("general") {
            SettingsGroup("通用") {
                ChoiceRow("主题模式", 0, 4, ThemeMode.entries, appearance.mode, ThemeMode::label,
                    leading = { Glyph(R.drawable.ic_theme) },
                ) { actions.setAppearance(appearance.copy(mode = it)) }
                DetailRow(SettingsDetail.COLORS, 1, 4, state, openDetail, summary = appearance.palette.label)
                DetailRow(SettingsDetail.OVERVIEW, 2, 4, state, openDetail)
                DetailRow(SettingsDetail.LOGS, 3, 4, state, openDetail)
            }
        }
        item("other") {
            SettingsGroup("其他") {
                DetailRow(SettingsDetail.ABOUT, 0, 1, state, openDetail)
            }
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column {
        SectionTitle(title)
        Column(verticalArrangement = Arrangement.spacedBy(RowGap)) { content() }
    }
}

@Composable
private fun DetailRow(detail: SettingsDetail, index: Int, count: Int, state: Dashboard,
                      open: (SettingsDetail) -> Unit, summary: String? = null) {
    SegmentedRow(detail.title, index, count, onClick = { open(detail) }, enabled = detail.available(state),
        leading = { Glyph(detail.icon) }, trailing = { Glyph(R.drawable.ic_right) },
        supporting = if (summary != null) ({ Text(summary) }) else null)
}

@Composable
internal fun ConnectionPage(state: Dashboard, scroll: LazyListState, active: Boolean, refresh: () -> Unit,
                            connect: (Int, String) -> Unit, showHeading: Boolean = true) {
    val draft = remember(active, state.session, state.port) { ControllerDraft(state.port) }
    val focus = LocalFocusManager.current
    val cancel = { focus.clearFocus(); draft.reset() }
    BackHandler(active && draft.changed, onBack = cancel)
    LazyColumn(Modifier.fillMaxSize().testTag("connection"), state = scroll, contentPadding = settingsPadding) {
        if (showHeading) item("heading") { SectionTitle(SettingsDetail.CONTROLLER.title) }
        item("controller") {
            ControllerGroup(state, draft, refresh, cancel) { port, secret ->
                cancel()
                connect(port, secret)
            }
        }
    }
}

@Composable
internal fun UpdatesPage(state: Dashboard, scroll: LazyListState, upgrade: (Update) -> Unit) {
    var confirmation by remember(state.session) { mutableStateOf<Update?>(null) }
    val canUpdate = state.version != null && !state.busy
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = settingsPadding,
        verticalArrangement = Arrangement.spacedBy(RowGap)) {
        Update.entries.forEachIndexed { index, target ->
            val core = target == Update.CORE
            item(target.name) {
                SegmentedRow(
                    title = if (core) "更新核心" else "更新面板", index = index, count = Update.entries.size,
                    onClick = { confirmation = target }, enabled = canUpdate,
                    leading = { Glyph(if (core) R.drawable.ic_chip else R.drawable.ic_globe) },
                    supporting = { Text(if (core) "当前版本  " + state.version.orEmpty() else "Web 面板资源") },
                    trailing = { if (state.updating == target) LoadingIndicator(Modifier.size(24.dp)) },
                )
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
            TextButton(onClick = { confirmation = null; upgrade(target) },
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

private val PaletteStyle.label get() = when (this) {
    PaletteStyle.TonalSpot -> "Tonal Spot"
    PaletteStyle.FruitSalad -> "Fruit Salad"
    else -> name
}

@Composable
internal fun ColorsPage(appearance: Appearance, scroll: LazyListState, change: (Appearance) -> Unit) {
    val supported = supportsDynamicColor
    val dark = appearance.mode.isDark(isSystemInDarkTheme())
    val seed = appearance.colorSeed()
    LazyColumn(Modifier.fillMaxSize().testTag("colors"), state = scroll, contentPadding = settingsPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item("dynamic") {
            SwitchRow("动态取色", 0, 1, supported && appearance.dynamicColor, supported, R.drawable.ic_dynamic,
                if (supported) "跟随系统壁纸配色" else "需要 Android 12 或更高版本") {
                change(appearance.copy(dynamicColor = it))
            }
        }
        item("palettes") {
            Column {
                SectionTitle("调色板")
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(RowGap)) {
                    PaletteStyle.entries.forEachIndexed { index, palette ->
                        val preview = remember(dark, seed, palette) { proxyLinkColors(dark, palette, seed) }
                        val selected = palette == appearance.palette
                        SegmentedListItem(
                            selected = selected,
                            onClick = { if (!selected) change(appearance.copy(palette = palette)) },
                            modifier = Modifier.fillMaxWidth(), colors = rowColors(),
                            shapes = selectionRowShapes(index, PaletteStyle.entries.size),
                            leadingContent = {
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    for (tone in listOf(preview.primary, preview.secondary, preview.tertiary)) {
                                        Box(Modifier.size(14.dp).background(tone, CircleShape))
                                    }
                                }
                            },
                            trailingContent = { if (selected) Glyph(R.drawable.ic_check, color = MaterialTheme.colorScheme.primary) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) { Text(palette.label) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AboutPage(scroll: LazyListState) {
    val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright)
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = settingsPadding,
        verticalArrangement = Arrangement.spacedBy(RowGap)) {
        item("app") {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Glyph(R.drawable.ic_launcher, modifier = Modifier.clip(CircleShape), size = 80.dp, color = Color.Unspecified)
                Text("ProxyLink", style = MaterialTheme.typography.headlineMedium)
            }
        }
        item("version") {
            ListItem(modifier = Modifier.clip(rowShapes(0, 2).shape), colors = colors,
                headlineContent = { Text("客户端版本") }, trailingContent = { Text(BuildConfig.VERSION_NAME) })
        }
        item("license") {
            ListItem(modifier = Modifier.clip(rowShapes(1, 2).shape), colors = colors,
                headlineContent = { Text("项目许可") }, trailingContent = { Text("MIT License") })
        }
    }
}

@Composable
private fun ControllerStatus(state: Dashboard, refresh: () -> Unit, refreshEnabled: Boolean) {
    ListItem(
        modifier = Modifier.clip(rowShapes(0, 3).shape),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
        leadingContent = { Glyph(R.drawable.ic_link) },
        headlineContent = { Text("$CONTROLLER_HOST:${state.port}") },
        supportingContent = {
            Text(state.version?.let { "核心版本  $it" }
                ?: state.message.ifBlank { if (state.busy) "正在连接…" else "未连接" })
        },
        trailingContent = {
            if (state.busy) LoadingIndicator(Modifier.size(24.dp))
            else FilledTonalButton(refresh, enabled = refreshEnabled, shapes = ButtonDefaults.shapes()) {
                Text(if (state.version == null) "重试" else "刷新")
            }
        },
    )
}

@Composable
private fun ControllerGroup(state: Dashboard, draft: ControllerDraft, refresh: () -> Unit,
                            cancel: () -> Unit, connect: (Int, String) -> Unit) {
    val port = parseControllerPort(draft.portText)
    val validSecret = validControllerSecret(draft.secret)
    val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright)
    Column {
        Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
            ControllerStatus(state, refresh, refreshEnabled = !draft.changed)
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
