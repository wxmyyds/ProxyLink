package io.github.wxmyyds.proxylink

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalLogMessages = staticCompositionLocalOf<SnackbarHostState?> { null }

// Never accept a filesystem path from a document picker or put the logs into the Intent.
internal fun writeLogDocument(resolver: ContentResolver, uri: Uri, snapshot: String) {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw IOException()
    val output = resolver.openOutputStream(uri, "wt") ?: throw IOException()
    output.bufferedWriter(Charsets.UTF_8).use { it.write(snapshot) }
}

@Composable
internal fun LogExportButton(text: String) {
    val resolver = LocalContext.current.contentResolver
    val messages = LocalLogMessages.current
    val scope = rememberCoroutineScope()
    // In memory only: a recreated picker must never export a different session's logs.
    var pending by remember { mutableStateOf<String?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val snapshot = pending
        if (uri == null || snapshot == null) {
            pending = null
            if (uri != null) scope.launch { messages?.showSnackbar("请重新导出日志") }
        } else scope.launch {
            val message = try {
                withContext(Dispatchers.IO) { writeLogDocument(resolver, uri, snapshot) }
                "日志已导出"
            } catch (_: IOException) {
                "日志保存失败，请检查保存位置"
            } catch (_: SecurityException) {
                "没有写入所选文件的权限"
            } catch (_: IllegalArgumentException) {
                "所选位置不可写"
            } finally {
                pending = null
            }
            messages?.showSnackbar(message)
        }
    }
    ActionIcon(R.drawable.ic_save, "导出日志", enabled = text.isNotEmpty() && pending == null) {
        pending = text
        val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        try {
            create.launch("ProxyLink-$time.txt")
        } catch (_: ActivityNotFoundException) {
            pending = null
            scope.launch { messages?.showSnackbar("没有可用的文件选择器") }
        }
    }
}
