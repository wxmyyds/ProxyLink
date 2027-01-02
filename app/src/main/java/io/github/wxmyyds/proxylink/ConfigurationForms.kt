@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun HotspotPage(state: HotspotState, scroll: LazyListState, save: (String) -> Unit) {
    var value by rememberSaveable(state.subnet) { mutableStateOf(state.subnet) }
    val gateway = hotspotGateway(value)
    val error = if (value.isNotEmpty() && gateway == null) "请输入私有网络地址（/16–/30），主机位须为 0" else null
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item("saved") {
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Glyph(R.drawable.ic_connections)
                        Text(if (state.subnet.isEmpty()) "Wi-Fi 热点网段" else "已保存的网段",
                            style = MaterialTheme.typography.titleSmall)
                    }
                    val headline = MaterialTheme.typography.headlineSmall
                    if (state.subnet.isEmpty()) Text("系统分配", style = headline)
                    else BasicText(state.subnet, style = headline.copy(color = colors.onPrimaryContainer),
                        maxLines = 1, autoSize = TextAutoSize.StepBased(14.sp, headline.fontSize))
                    if (!state.failed && state.message.isNotEmpty()) {
                        Text(state.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item("subnet") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConfigField("自定义 IPv4 网段", "hotspot-subnet", value, KeyboardType.Ascii, !state.saving, error,
                    supporting = error ?: if (gateway == null) "私有网段 /16–/30，例如 192.168.1.0/24"
                        else "网关预览：${gateway.substringBefore('/')}") {
                    if (it.length <= 32) value = it
                }
                if (state.failed) Text(state.message, Modifier.padding(horizontal = 16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error,
                    style = MaterialTheme.typography.bodyMedium)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = !state.saving && (value.isNotEmpty() || state.subnet.isNotEmpty()),
                        onClick = {
                            focus.clearFocus()
                            if (state.subnet.isEmpty()) value = "" else save("")
                        }) { Text("恢复系统默认") }
                    Button(onClick = { focus.clearFocus(); save(value) }, enabled = gateway != null && !state.saving,
                        shapes = ButtonDefaults.shapes(), modifier = Modifier.heightIn(min = 48.dp)) {
                        if (state.saving) LoadingIndicator(Modifier.size(ButtonDefaults.IconSize))
                        else Glyph(R.drawable.ic_save, size = ButtonDefaults.IconSize)
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(if (state.saving) "保存中" else "保存网段")
                    }
                }
            }
        }
        item("instructions") {
            Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
                SectionTitle("使用说明")
                val rows = ListItemDefaults.colors(containerColor = colors.surfaceBright)
                ListItem(modifier = Modifier.clip(rowShapes(0, 2).shape), colors = rows,
                    leadingContent = { Glyph(R.drawable.ic_chip) }, headlineContent = { Text("首次启用") },
                    supportingContent = { Text("在 LSP 中启用 ProxyLink，勾选推荐的网络共享作用域，然后重启设备。") })
                ListItem(modifier = Modifier.clip(rowShapes(1, 2).shape), colors = rows,
                    leadingContent = { Glyph(R.drawable.ic_sync) }, headlineContent = { Text("更改网段后") },
                    supportingContent = { Text("同步后关闭再开启热点。网段与上游网络冲突时，由系统重新分配。") })
            }
        }
    }
}

@Composable
internal fun SubscriptionEditor(state: Dashboard, draft: SubscriptionDraft, actions: DashboardActions) {
    val scroll = rememberLazyListState()
    val address = draft.address
    val editable = state.subscriptionBlocker == null && !draft.saving
    val canSave = state.canAddSubscription && draft.validName && address != null
    var confirm by remember(draft, state.session) { mutableStateOf(false) }
    BackHandler { actions.dismissSubscription() }
    Scaffold(Modifier.imePadding(), containerColor = MaterialTheme.colorScheme.background) { padding ->
        PageLayout(if (draft.external) "导入订阅" else "添加订阅", rememberTopAppBarState(), 960.dp,
            Modifier.padding(padding).consumeWindowInsets(padding), showBack = true) {
            Column(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll, contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Text(state.subscriptionBlocker ?: "写入本机 ProxyLink 模块，启动或重启后端后生效。只添加节点来源，不替换规则和代理组。")
                    }
                    item {
                        ConfigField("订阅名称", "subscription-name", draft.name, KeyboardType.Text, editable,
                            if (draft.name.isEmpty() || draft.validName) null else "名称无效") {
                            actions.editSubscription(it, draft.url)
                        }
                    }
                    item {
                        ConfigField("订阅地址", "subscription-url", draft.url, KeyboardType.Uri, editable,
                            if (draft.url.isEmpty() || address != null) null else "地址无效") {
                            actions.editSubscription(draft.name, it)
                        }
                    }
                    val error = draft.error ?: when {
                        draft.name.isNotEmpty() && !draft.validName -> "请使用 1–80 个字符的名称，不要使用网址、首尾空格或保留名称"
                        draft.url.isNotEmpty() && address == null -> "请输入完整的 HTTP 或 HTTPS 订阅地址，不能包含用户名或密码"
                        else -> null
                    }
                    if (error != null) item {
                        Text(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                    }
                    if (address != null) item {
                        Text("来源：${address.scheme}://${address.host}:${address.port}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                FormAction("保存", R.drawable.ic_save, Modifier.align(Alignment.End), expanded = !scroll.canScrollBackward,
                    enabled = canSave, busy = draft.saving) { confirm = true }
            }
        }
    }
    if (confirm && canSave) AlertDialog(
        onDismissRequest = { confirm = false }, title = { Text("添加到本机模块？") },
        text = { Text("仅在信任来源时保存。Mihomo 将从 ${address.scheme}://${address.host}:${address.port} 下载订阅。" +
            if (address.isHttps) "" else "HTTP 会明文传输订阅内容和凭据。") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        confirmButton = { TextButton(onClick = { confirm = false; actions.saveSubscription() }) { Text("确认添加") } },
    )
}
