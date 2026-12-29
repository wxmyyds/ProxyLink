@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val model: DashboardModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { ExpressiveDashboard(model) }
    }
}

@Composable
private fun ExpressiveDashboard(model: DashboardModel) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(context)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> expressiveLightColorScheme()
    }
    MaterialExpressiveTheme(colorScheme = colors) {
        val state by model.state.collectAsStateWithLifecycle()
        var page by rememberSaveable { mutableIntStateOf(0) }
        var pairing by remember { mutableStateOf(false) }
        Scaffold { insets ->
            Column(
                Modifier.padding(insets).fillMaxSize().padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("ProxyLink", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                    TextButton(onClick = { pairing = true }, enabled = !state.busy) { Text("密钥") }
                    FilledTonalButton(onClick = model::refresh, enabled = !state.busy) { Text("刷新") }
                }
                Surface(shape = RoundedCornerShape(32.dp), color = colors.primaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("本机控制器  ·  127.0.0.1:9090", style = MaterialTheme.typography.labelLarge)
                            Text(state.version ?: if (state.busy) "连接中" else "未连接",
                                style = MaterialTheme.typography.headlineLarge)
                            if (state.message.isNotEmpty()) Text(state.message, Modifier.padding(top = 6.dp))
                        }
                        if (state.busy) LoadingIndicator(Modifier.size(46.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                    listOf("节点", "日志", "更新").forEachIndexed { index, label ->
                        ToggleButton(
                            checked = index == page,
                            onCheckedChange = { page = index },
                            modifier = Modifier.weight(1f),
                            shapes = when (index) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                1 -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                else -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            },
                        ) { Text(label) }
                    }
                }
                Box(Modifier.weight(1f)) {
                    when (page) {
                        0 -> Selectors(state, model::choose)
                        1 -> Logs(state, model)
                        2 -> Updates(state, model::upgrade)
                    }
                }
            }
        }
        if (pairing) SecretDialog(onDismiss = { pairing = false }) {
            pairing = false
            model.connect(it)
        }
    }
}

@Composable
private fun SecretDialog(onDismiss: () -> Unit, onConnect: (String) -> Unit) {
    var secret by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("控制器密钥") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("填写配置中的 secret，不含引号。未启用鉴权可留空。仅本次会话有效。")
                OutlinedTextField(
                    value = secret, onValueChange = { secret = it }, singleLine = true,
                    label = { Text("密钥") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = { Button(onClick = { onConnect(secret) }) { Text("连接") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun Selectors(state: Dashboard, choose: (Group, String) -> Unit) {
    var opened by remember { mutableStateOf<String?>(null) }
    if (state.groups.isEmpty() && !state.busy) {
        Text(if (state.version == null) "请先启动服务，再刷新连接。" else "没有可手动切换的代理组。")
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(state.groups, key = { it.name }) { group ->
            Surface(
                onClick = { opened = group.name }, enabled = !state.busy && group.choices.isNotEmpty(),
                shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(group.name, style = MaterialTheme.typography.titleMedium)
                        Text(group.current, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    Text("${group.choices.size} 项", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    val group = state.groups.find { it.name == opened } ?: return
    AlertDialog(
        onDismissRequest = { opened = null }, title = { Text(group.name) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(group.choices) { node ->
                    Surface(onClick = { opened = null; choose(group, node) }, enabled = !state.busy,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = node == group.current, onClick = null)
                            Text(node, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { opened = null }) { Text("关闭") } },
    )
}

@Composable
private fun Logs(state: Dashboard, model: DashboardModel) {
    var paused by rememberSaveable { mutableStateOf(false) }
    if (!paused && state.version != null) {
        LifecycleStartEffect(model) {
            model.startLogs()
            onStopOrDispose { model.stopLogs() }
        }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                paused -> "已暂停"
                state.version == null -> "请先连接控制器"
                else -> state.logStatus
            }, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { paused = !paused }) { Text(if (paused) "继续" else "暂停") }
            TextButton(enabled = !paused && state.version != null, onClick = {
                model.stopLogs()
                model.startLogs()
            }) { Text("重连") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(state.logs.asReversed()) { line ->
                Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Updates(state: Dashboard, upgrade: (Update) -> Unit) {
    var confirmation by remember { mutableStateOf<Update?>(null) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(listOf(Update.PANEL, Update.CORE)) { target ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (target == Update.CORE) "代理核心" else "Web 面板",
                        style = MaterialTheme.typography.titleLarge)
                    Text(if (target == Update.CORE) "由核心检查版本并安装更新，期间网络可能短暂中断。"
                        else "由核心更新 external-ui 资源，不影响模块管理页。")
                    Button(onClick = { confirmation = target }, enabled = state.version != null && !state.busy) {
                        Text(if (target == Update.CORE) "更新核心" else "更新面板")
                    }
                }
            }
        }
    }
    val target = confirmation ?: return
    AlertDialog(
        onDismissRequest = { confirmation = null },
        title = { Text(if (target == Update.CORE) "更新并重启核心？" else "更新 Web 面板？") },
        text = { Text("操作由当前连接的服务执行，提交后不能通过关闭应用撤销。") },
        confirmButton = {
            Button(onClick = { confirmation = null; upgrade(target) }, enabled = !state.busy) { Text("确认更新") }
        },
        dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } },
    )
}
