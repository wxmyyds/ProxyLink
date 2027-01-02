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
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle

internal class BackendDraft(private val saved: Backend, private val hasSecret: Boolean) {
    var type by mutableStateOf(saved.type)
    var protocol by mutableStateOf(saved.protocol)
    var host by mutableStateOf(saved.host)
    var port by mutableStateOf(saved.port.toString())
    var secret by mutableStateOf("")
    var cleared by mutableStateOf(false)
    val endpointChanged get() = type != saved.type || protocol != saved.protocol ||
        host != saved.host || port != saved.port.toString()
    var submitted by mutableStateOf(false)
    fun keepSecret(endpoint: Backend?) = hasSecret && endpoint == saved && !cleared && secret.isEmpty()
    val changed get() = endpointChanged || cleared || secret.isNotEmpty()

    // Neither a saved credential nor an unsubmitted replacement follows an address edit.
    fun changeTarget(edit: () -> Unit) {
        edit()
        submitted = false
        secret = ""
    }
}

internal enum class SettingsDetail(
    val title: String, val summary: String, val icon: Int, private val needsConnection: Boolean = true,
) {
    BACKEND("后端", "后端类型、连接地址和密钥", R.drawable.ic_link, needsConnection = false),
    SUBSCRIPTIONS("订阅", "查看用量、添加和更新订阅", R.drawable.ic_cloud_download),
    RULES("规则", "查看运行规则，编辑匹配顺序和启用状态", R.drawable.ic_filter),
    UPDATES("在线更新", "更新核心、Web 面板或重启后端", R.drawable.ic_sync),
    THEME("主题设置", "配色、明暗模式和返回动画", R.drawable.ic_theme, needsConnection = false),
    HOTSPOT("LSP Hook", "替换 Wi-Fi 热点的 IPv4 网段", R.drawable.ic_connections, needsConnection = false),
    LOGS("日志", "查看和筛选核心运行日志", R.drawable.ic_article),
    ABOUT("关于", "客户端版本与项目许可", R.drawable.ic_info, needsConnection = false);

    fun available(state: Dashboard) = !needsConnection ||
        (this == UPDATES && (state.updating == Update.CORE || state.restarting)) ||
        (this == SUBSCRIPTIONS && state.moduleBlocker == null) ||
        (state.version != null && (state.backend.mihomo || (this != SUBSCRIPTIONS && this != RULES)))
}

private val settingsPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 40.dp)

private val settingsGroups = listOf(
    "核心" to listOf(SettingsDetail.BACKEND, SettingsDetail.SUBSCRIPTIONS, SettingsDetail.RULES, SettingsDetail.UPDATES),
    "通用" to listOf(SettingsDetail.THEME, SettingsDetail.HOTSPOT, SettingsDetail.LOGS),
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
                                detail == SettingsDetail.RULES -> "仅支持 Mihomo 规则"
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
                         connect: (Backend, String?, Boolean) -> Unit, form: MutableState<BackendDraft>, showHeading: Boolean = true) {
    var draft by form
    val focus = LocalFocusManager.current
    val cancel = { focus.clearFocus(); draft = BackendDraft(state.backend, state.hasSecret) }
    BackHandler(active && draft.changed, onBack = cancel)
    val port = parseControllerPort(draft.port)
    val endpoint = remember(draft.type, draft.protocol, draft.host, port) {
        Backend.parse(draft.type, draft.protocol, draft.host, port ?: DEFAULT_PORT)
    }
    val keepSecret = draft.keepSecret(endpoint)
    val validSecret = validControllerSecret(draft.secret)
    val enabled = active && !state.busy
    val resetRequired = state.needsExplicitReset(endpoint, draft.secret)
    val canSave = enabled && endpoint != null && port != null && validSecret &&
        !(state.backendReadError && keepSecret) && (!resetRequired || draft.cleared)
    // Keep the entire form viewport above the action, including while the IME is open.
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("connection"), state = scroll,
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showHeading) item("heading") { SectionTitle(SettingsDetail.BACKEND.title) }
            item("choices") {
                Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                    ChoiceRow("后端类型", 0, 2, BackendType.entries, draft.type, BackendType::label,
                        leading = { Glyph(R.drawable.ic_chip) }, enabled = enabled,
                        supporting = { Text(if (draft.type == BackendType.MIHOMO) "External Controller" else "Clash API") },
                    ) { draft.changeTarget { draft.type = it } }
                    ChoiceRow("通信协议", 1, 2, BackendProtocol.entries, draft.protocol, { it.name },
                        leading = { Glyph(R.drawable.ic_globe) }, enabled = enabled,
                        supporting = { Text(if (draft.protocol == BackendProtocol.HTTP) "仅限本机连接" else "验证服务器证书") },
                    ) { draft.changeTarget { draft.protocol = it } }
                }
            }
            item("host") {
                ConfigField("主机", "controller-host", draft.host, KeyboardType.Uri, enabled,
                    when {
                        endpoint != null -> null
                        draft.protocol == BackendProtocol.HTTP -> "HTTP 仅限本机，远程连接请选择 HTTPS"
                        else -> "请输入有效的域名或 IP 地址"
                    }) { host -> draft.changeTarget { draft.host = host } }
            }
            item("port") {
                ConfigField("端口", "controller-port", draft.port, KeyboardType.Number, enabled,
                    if (port == null) "请输入 1–65535 的整数端口" else null,
                ) { value -> draft.changeTarget { draft.port = value } }
            }
            item("secret") {
                ConfigField("密钥", "controller-secret", draft.secret, KeyboardType.Password, enabled,
                    if (validSecret) null else "不能包含空格、换行或非 ASCII 字符",
                    trailing = if (keepSecret || (resetRequired && !draft.cleared)) ({
                        val label = if (resetRequired) "重置无法读取的后端设置" else "移除已保存密钥"
                        ActionIcon(R.drawable.ic_close, label, enabled = enabled) { draft.cleared = true }
                    }) else null,
                ) { draft.submitted = false; draft.secret = it }
            }
            if (draft.changed || state.version == null) item("feedback") {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End) {
                    if (draft.changed) {
                        if (draft.submitted && !state.busy && state.version == null && state.message.isNotEmpty()) {
                            Text(state.message, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        TextButton(onClick = cancel, enabled = enabled) { Text("取消") }
                    } else {
                        Text(if (state.busy) "正在连接…" else state.message.ifBlank { "未连接" },
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = refresh, enabled = enabled) { Text("重试") }
                    }
                }
            }
        }
        FormAction("保存并连接", R.drawable.ic_save, Modifier.align(Alignment.End),
            expanded = !scroll.canScrollBackward, enabled = canSave, busy = state.busy) {
            if (endpoint != null) {
                focus.clearFocus()
                draft.submitted = true
                connect(endpoint, if (keepSecret) null else draft.secret, resetRequired && draft.cleared)
            }
        }
    }
}

@Composable
internal fun FormAction(label: String, icon: Int, modifier: Modifier, expanded: Boolean,
                        enabled: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Extended FAB has no enabled parameter. Block both touch and accessibility activation.
    val semantics = if (enabled) Modifier.semantics { contentDescription = label }
        else Modifier.clearAndSetSemantics { role = Role.Button; contentDescription = label; disabled() }
    SmallExtendedFloatingActionButton(
        modifier = modifier.padding(16.dp).then(semantics), expanded = expanded, text = { Text(label) },
        icon = { if (busy) LoadingIndicator(Modifier.size(24.dp)) else Glyph(icon) },
        containerColor = if (enabled) colors.primaryContainer else colors.surfaceContainerHighest,
        contentColor = if (enabled) colors.onPrimaryContainer else colors.onSurface.copy(alpha = .38f),
        onClick = { if (enabled) onClick() },
    )
}

@Composable
internal fun UpdatesPage(state: Dashboard, scroll: LazyListState, upgrade: (Update) -> Unit, restart: () -> Unit) {
    var confirmation by remember(state.session, state.version) { mutableStateOf<Update?>(null) }
    var confirmRestart by remember(state.session, state.version) { mutableStateOf(false) }
    val canUpdate = state.version != null && !state.busy
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = settingsPadding,
        verticalArrangement = Arrangement.spacedBy(RowGap)) {
        state.backend.updates.forEachIndexed { index, target ->
            val core = target == Update.CORE
            item(target.name) {
                SegmentedRow(
                    title = if (core) "更新核心" else if (state.backend.mihomo) "安装或更新面板" else "更新面板", index = index, count = state.backend.updates.size,
                    onClick = { confirmation = target }, enabled = canUpdate,
                    leading = { Glyph(if (core) R.drawable.ic_chip else R.drawable.ic_globe) },
                    supporting = { Text(when {
                        !core && state.backend.mihomo -> "手动下载浏览器面板，不影响模块 WebUI"
                        !core -> "更新浏览器中的控制面板"
                        state.restarting -> "重启期间暂不可用"
                        state.version == null -> state.message
                        else -> "当前版本  " + state.version
                    }) },
                    trailing = { if (state.updating == target) LoadingIndicator(Modifier.size(24.dp)) },
                )
            }
        }
        if (state.backend.mihomo) item("restart") {
            Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { confirmRestart = true }, enabled = canUpdate,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("重启后端") }
                if (state.restarting) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if (state.version != null) "正在提交重启请求…" else "正在等待后端恢复…",
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
    if (confirmRestart) AlertDialog(
        onDismissRequest = { confirmRestart = false },
        title = { Text("重启后端？") },
        text = { Text("将重启 ${state.backend.base} 上的 Mihomo，当前网络连接可能短暂中断。") },
        confirmButton = { TextButton(onClick = { confirmRestart = false; restart() }, enabled = canUpdate) { Text("确认重启") } },
        dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text("取消") } },
    )
    val target = confirmation ?: return
    AlertDialog(
        onDismissRequest = { confirmation = null },
        title = { Text(when {
            target == Update.CORE -> "更新并重启核心？"
            state.backend.mihomo -> "安装或更新 Web 面板？"
            else -> "更新 Web 面板？"
        }) },
        text = { Text(if (target == Update.CORE) "更新后核心将重启，网络可能短暂中断。"
            else "由后端下载并替换浏览器面板文件，不影响模块 WebUI。") },
        confirmButton = {
            TextButton(onClick = { confirmation = null; upgrade(target) },
                enabled = canUpdate) { Text(if (target == Update.PANEL && state.backend.mihomo) "确认下载" else "确认更新") }
        },
        dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } },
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
                Surface(Modifier.size(80.dp), shape = CircleShape, color = colorResource(R.color.route_background)) {
                    Box(contentAlignment = Alignment.Center) {
                        Glyph(R.drawable.ic_launcher, modifier = Modifier.requiredSize(108.dp),
                            color = colorResource(R.color.route_foreground))
                    }
                }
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
internal fun ConfigField(label: String, tag: String, value: String, keyboard: KeyboardType,
                         enabled: Boolean, problem: String?,
                         trailing: (@Composable () -> Unit)? = null, supporting: String? = null,
                         change: (String) -> Unit) {
    Surface(shape = rowShapes(0, 1).shape, color = MaterialTheme.colorScheme.surfaceBright) {
        OutlinedTextField(value, change, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag(tag)
            .semantics { if (problem != null) error(problem) },
            enabled = enabled, singleLine = true, isError = problem != null, label = { Text(label) },
            shape = MaterialTheme.shapes.extraSmall, trailingIcon = trailing,
            supportingText = if (supporting != null) ({ Text(supporting) }) else null,
            visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation()
                else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        )
    }
}
