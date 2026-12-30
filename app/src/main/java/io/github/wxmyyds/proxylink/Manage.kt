@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun ConnectionPrompt(state: Dashboard, actions: DashboardActions, pair: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        item {
            if (state.busy) LoadingIndicator(Modifier.size(64.dp))
            else Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Glyph(R.drawable.ic_link, modifier = Modifier.padding(20.dp), size = 40.dp)
            }
            Spacer(Modifier.height(20.dp))
            Text(if (state.busy) "正在连接" else "连接本机控制器", style = MaterialTheme.typography.headlineSmall)
            Text("127.0.0.1:9090", Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.message.isNotBlank()) Text(state.message, Modifier.padding(vertical = 10.dp),
                color = if (state.busy) LocalContentColor.current else MaterialTheme.colorScheme.error)
            if (!state.busy) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(actions::refresh) { Text("重试") }
                Button(pair) { Text("设置密钥") }
            }
        }
    }
}

@Composable
internal fun ManagePage(state: Dashboard, actions: DashboardActions, pair: () -> Unit) {
    var confirmation by remember { mutableStateOf<Update?>(null) }
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 24.dp)) {
        item {
            Surface(shape = RoundedCornerShape(28.dp), color = colors.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("本机控制器")
                    Text("127.0.0.1:9090", style = MaterialTheme.typography.headlineSmall)
                    Text(state.version?.let { "核心版本  $it" } ?: state.message.ifBlank { "正在连接…" },
                        style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(pair, enabled = !state.busy) {
                            Glyph(R.drawable.ic_key, size = 18.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("设置密钥")
                        }
                        FilledTonalButton(actions::refresh, enabled = !state.busy) {
                            Text(if (state.busy) "请稍候" else "刷新")
                        }
                    }
                }
            }
            SectionTitle("在线更新", Modifier.padding(start = 6.dp, top = 24.dp, bottom = 12.dp))
        }
        Update.entries.forEachIndexed { index, target ->
            val core = target == Update.CORE
            item {
                Surface(shape = groupedShape(index, Update.entries.size), color = colors.surfaceBright) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(shape = CircleShape, color = colors.surface) {
                                Glyph(if (core) R.drawable.ic_chip else R.drawable.ic_globe,
                                    modifier = Modifier.padding(11.dp), color = colors.primary)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                SectionTitle(if (core) "代理核心" else "Web 面板")
                                Text(if (core) "由核心检查并安装新版本，重启期间网络可能短暂中断。"
                                    else "更新控制器的网页资源，不影响模块管理页。",
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        FilledTonalButton(onClick = { confirmation = target }, modifier = Modifier.align(Alignment.End),
                            enabled = state.version != null && !state.busy) {
                            if (state.updating == target) {
                                LoadingIndicator(Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("正在更新…")
                            } else Text(if (core) "更新核心" else "更新面板")
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("ProxyLink 客户端", style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant)
                Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.labelLarge,
                    color = colors.primary)
            }
        }
    }
    val target = confirmation ?: return
    AlertDialog(
        onDismissRequest = { confirmation = null },
        title = { Text(if (target == Update.CORE) "更新并重启核心？" else "更新 Web 面板？") },
        text = { Text("操作由当前连接的服务执行，提交后不能通过关闭应用撤销。") },
        confirmButton = {
            Button(onClick = { confirmation = null; actions.upgrade(target) },
                enabled = state.version != null && !state.busy) { Text("确认更新") }
        },
        dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } },
    )
}

@Composable
internal fun SecretDialog(onDismiss: () -> Unit, onConnect: (String) -> Unit) {
    var secret by remember { mutableStateOf("") }
    val valid = secret.all { it in '!'..'~' }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("控制器密钥") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("填写配置中的 secret，不含引号。未启用鉴权可留空。仅本次会话有效。")
                OutlinedTextField(
                    value = secret, onValueChange = { secret = it }, singleLine = true, isError = !valid,
                    label = { Text("密钥") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (!valid) Text("不能包含空格、换行或非 ASCII 字符", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { Button(onClick = { onConnect(secret) }, enabled = valid) { Text("连接") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
