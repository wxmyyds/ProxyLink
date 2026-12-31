@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle

private class BackendDraft(private val saved: Backend, private val hasSecret: Boolean) {
    var type by mutableStateOf(saved.type)
    var protocol by mutableStateOf(saved.protocol)
    var host by mutableStateOf(saved.host)
    var port by mutableStateOf(saved.port.toString())
    var secret by mutableStateOf("")
    var cleared by mutableStateOf(false)
    val endpointChanged get() = type != saved.type || protocol != saved.protocol ||
        host != saved.host || port != saved.port.toString()
    val keepSecret get() = hasSecret && !endpointChanged && !cleared && secret.isEmpty()
    val changed get() = endpointChanged || cleared || secret.isNotEmpty()

    // Neither a saved credential nor an unsubmitted replacement follows an address edit.
    fun changeTarget(edit: () -> Unit) {
        edit()
        secret = ""
    }
}

internal enum class SettingsDetail(
    val title: String, val summary: String, val icon: Int, private val needsConnection: Boolean = true,
) {
    BACKEND("后端", "后端类型、连接地址和密钥", R.drawable.ic_link, needsConnection = false),
    SUBSCRIPTIONS("订阅", "查看用量、到期时间和更新订阅", R.drawable.ic_cloud_download),
    UPDATES("在线更新", "更新核心或 Web 面板", R.drawable.ic_sync),
    THEME("主题设置", "配色、明暗模式和返回动画", R.drawable.ic_theme, needsConnection = false),
    OVERVIEW("概览", "分组、排序和清理连接统计", R.drawable.ic_overview),
    LOGS("日志", "查看和筛选核心运行日志", R.drawable.ic_article),
    ABOUT("关于", "客户端版本与项目许可", R.drawable.ic_info, needsConnection = false);

    fun available(state: Dashboard) = !needsConnection || (state.version != null &&
        (this != SUBSCRIPTIONS || state.backend.mihomo))
}

private val settingsPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 40.dp)

private val settingsGroups = listOf(
    "核心" to listOf(SettingsDetail.BACKEND, SettingsDetail.SUBSCRIPTIONS, SettingsDetail.UPDATES),
    "通用" to listOf(SettingsDetail.THEME, SettingsDetail.OVERVIEW, SettingsDetail.LOGS),
    "其他" to listOf(SettingsDetail.ABOUT),
)

@Composable
internal fun SettingsPage(state: Dashboard, scroll: LazyListState, openDetail: (SettingsDetail) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("settings"), state = scroll, contentPadding = settingsPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((title, details) in settingsGroups) {
            item(title) {
                SettingsGroup(title) {
                    details.forEachIndexed { index, detail ->
                        SegmentedRow(detail.title, index, details.size, onClick = { openDetail(detail) },
                            enabled = detail.available(state), leading = { Glyph(detail.icon) },
                            supporting = { Text(when {
                                state.backend.mihomo -> detail.summary
                                detail == SettingsDetail.UPDATES -> "更新 Web 面板"
                                detail == SettingsDetail.SUBSCRIPTIONS -> "sing-box 不提供代理订阅列表"
                                else -> detail.summary
                            }) }, trailing = { Glyph(R.drawable.ic_right) })
                    }
                }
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
internal fun BackendPage(state: Dashboard, scroll: LazyListState, active: Boolean, refresh: () -> Unit,
                         connect: (Backend, String?) -> Unit, showHeading: Boolean = true) {
    var draft by remember(active, state.session, state.backend, state.hasSecret) {
        mutableStateOf(BackendDraft(state.backend, state.hasSecret))
    }
    val focus = LocalFocusManager.current
    val cancel = { focus.clearFocus(); draft = BackendDraft(state.backend, state.hasSecret) }
    BackHandler(active && draft.changed, onBack = cancel)
    LazyColumn(Modifier.fillMaxSize().testTag("connection"), state = scroll, contentPadding = settingsPadding) {
        if (showHeading) item("heading") { SectionTitle(SettingsDetail.BACKEND.title) }
        item("backend") {
            BackendForm(state, draft, refresh, cancel) { backend, secret ->
                focus.clearFocus()
                connect(backend, secret)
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
        state.backend.updates.forEachIndexed { index, target ->
            val core = target == Update.CORE
            item(target.name) {
                SegmentedRow(
                    title = if (core) "更新核心" else "更新面板", index = index, count = state.backend.updates.size,
                    onClick = { confirmation = target }, enabled = canUpdate,
                    leading = { Glyph(if (core) R.drawable.ic_chip else R.drawable.ic_globe) },
                    supporting = { Text(if (core) "当前版本  " + state.version.orEmpty() else "更新浏览器中的控制面板") },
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
    // Don't offer edits to placeholder preferences while the current backend's archive is loading.
    if (state.historyLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        return
    }
    val history = state.history
    val canClear = state.canClearHistory
    var confirming by remember(state.session, state.backend, canClear) { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("options") {
            Column {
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
internal fun ThemeSettingsPage(appearance: Appearance, scroll: LazyListState, change: (Appearance) -> Unit) {
    val supported = supportsDynamicColor
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = settingsPadding,
        verticalArrangement = Arrangement.spacedBy(RowGap)) {
        item("dynamic") {
            SwitchRow("动态取色", 0, 4, supported && appearance.dynamicColor, supported, R.drawable.ic_dynamic,
                if (supported) "跟随系统壁纸配色" else "需要 Android 12 或更高版本") {
                change(appearance.copy(dynamicColor = it))
            }
        }
        item("palette") {
            ChoiceRow("调色板", 1, 4, PaletteStyle.entries, appearance.palette, PaletteStyle::label,
                supporting = { Text("选择界面配色风格") },
                leading = { Glyph(R.drawable.ic_palette) },
            ) { change(appearance.copy(palette = it)) }
        }
        item("mode") {
            ChoiceRow("主题模式", 2, 4, ThemeMode.entries, appearance.mode, ThemeMode::label,
                supporting = { Text("跟随系统或指定深浅色") },
                leading = { Glyph(R.drawable.ic_theme) },
            ) { change(appearance.copy(mode = it)) }
        }
        item("predictive-back") {
            val available = supportsPredictiveBack
            SwitchRow("预测性返回动画", 3, 4, available && appearance.predictiveBack, available, R.drawable.ic_swipe,
                if (available) "侧滑返回时预览上一页" else "需要 Android 14 或更高版本") {
                change(appearance.copy(predictiveBack = it))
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
private fun BackendStatus(state: Dashboard, refresh: () -> Unit, refreshEnabled: Boolean) {
    ListItem(
        modifier = Modifier.clip(rowShapes(0, 1).shape),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
        leadingContent = { Glyph(R.drawable.ic_link) },
        headlineContent = { Text(state.backend.address) },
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
private fun BackendForm(state: Dashboard, draft: BackendDraft, refresh: () -> Unit,
                        cancel: () -> Unit, connect: (Backend, String?) -> Unit) {
    val port = parseControllerPort(draft.port)
    val endpoint = Backend.parse(draft.type, draft.protocol, draft.host, port ?: DEFAULT_PORT)
    val validSecret = validControllerSecret(draft.secret)
    val enabled = !state.busy
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackendStatus(state, refresh, refreshEnabled = !draft.changed)
        Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
            ChoiceRow("后端类型", 0, 2, BackendType.entries, draft.type, BackendType::label,
                leading = { Glyph(R.drawable.ic_chip) }, enabled = enabled,
                supporting = { Text(if (draft.type == BackendType.MIHOMO) "External Controller" else "Clash API") },
            ) { draft.changeTarget { draft.type = it } }
            ChoiceRow("协议", 1, 2, BackendProtocol.entries, draft.protocol, { it.name },
                leading = { Glyph(R.drawable.ic_globe) }, enabled = enabled,
                supporting = { Text(if (draft.protocol == BackendProtocol.HTTP) "仅限本机连接" else "验证服务器证书") },
            ) { draft.changeTarget { draft.protocol = it } }
        }
        Surface(shape = rowShapes(0, 1).shape, color = MaterialTheme.colorScheme.surfaceBright) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BackendField("主机", "controller-host", draft.host, KeyboardType.Uri, enabled,
                    error = endpoint == null,
                    hint = when {
                        endpoint != null -> "域名或 IP 地址，不含协议和端口"
                        draft.protocol == BackendProtocol.HTTP -> "HTTP 仅限本机，远程连接请选择 HTTPS"
                        else -> "请输入有效的域名或 IP 地址"
                    }) { host -> draft.changeTarget { draft.host = host } }
                BackendField("端口", "controller-port", draft.port, KeyboardType.Number, enabled,
                    error = port == null,
                    hint = if (port == null) "请输入 1–65535 的整数端口" else "管理接口端口，不是代理端口",
                ) { value -> draft.changeTarget { draft.port = value } }
                BackendField("密钥", "controller-secret", draft.secret, KeyboardType.Password, enabled,
                    error = !validSecret, hint = when {
                        !validSecret -> "不能包含空格、换行或非 ASCII 字符"
                        draft.keepSecret -> "已加密保存，输入新密钥可替换"
                        draft.cleared -> "保存后移除密钥"
                        else -> "未启用鉴权可留空，密钥将加密保存"
                    },
                    trailing = if (draft.keepSecret) ({
                        ActionIcon(R.drawable.ic_close, "移除已保存密钥", enabled = enabled) { draft.cleared = true }
                    }) else null,
                ) { draft.secret = it }
            }
        }
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (draft.changed) TextButton(onClick = cancel, enabled = enabled) { Text("取消") }
            Button(onClick = {
                if (endpoint != null && port != null) connect(endpoint, if (draft.keepSecret) null else draft.secret)
            }, enabled = enabled && port != null && endpoint != null && validSecret,
                shapes = ButtonDefaults.shapes()) { Text("保存并连接") }
        }
    }
}

@Composable
private fun BackendField(label: String, tag: String, value: String, keyboard: KeyboardType,
                         enabled: Boolean, error: Boolean, hint: String,
                         trailing: (@Composable () -> Unit)? = null, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth().testTag(tag),
        enabled = enabled, singleLine = true, isError = error, label = { Text(label) },
        shape = MaterialTheme.shapes.extraSmall, supportingText = { Text(hint) }, trailingIcon = trailing,
        visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation()
            else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    )
}
