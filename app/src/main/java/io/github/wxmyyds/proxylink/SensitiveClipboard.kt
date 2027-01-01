package io.github.wxmyyds.proxylink

import android.content.ClipDescription
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalMessages = staticCompositionLocalOf<SnackbarHostState?> { null }

// SelectionContainer uses LocalClipboard too. Mark both system selection copies and
// explicit copy actions sensitive, without reading the previous clipboard contents.
@Composable
internal fun rememberSensitiveClipboard(): Clipboard {
    val system = LocalClipboard.current
    val messages = LocalMessages.current
    val scope = rememberCoroutineScope()
    return remember(system, messages, scope) {
        object : Clipboard by system {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                if (clipEntry == null) return
                clipEntry.clipData.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
                val message = try {
                    system.setClipEntry(clipEntry)
                    // Android 13 and later already present a system copy notification.
                    if (Build.VERSION.SDK_INT >= 33) return else "已复制"
                } catch (e: CancellationException) {
                    throw e
                } catch (_: RuntimeException) {
                    "无法复制到剪贴板"
                }
                if (messages != null) scope.launch { messages.showSnackbar(message) }
            }
        }
    }
}
