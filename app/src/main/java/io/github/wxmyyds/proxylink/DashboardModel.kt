package io.github.wxmyyds.proxylink

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONException

internal data class Dashboard(
    val version: String? = null,
    val groups: List<Group> = emptyList(),
    val busy: Boolean = false,
    val message: String = "",
    val logs: List<String> = emptyList(),
    val logStatus: String = "",
)

internal class DashboardModel : ViewModel() {
    private val mutable = MutableStateFlow(Dashboard())
    val state = mutable.asStateFlow()
    private var controller = Controller("")
    private var stream: Job? = null

    init { refresh() }

    fun connect(secret: String) {
        if (state.value.busy) return
        if (secret.any { it !in '!'..'~' }) {
            mutable.update { it.copy(message = "密钥不能包含空格、换行或非 ASCII 字符") }
            return
        }
        stopLogs()
        mutable.value = Dashboard()
        controller = Controller(secret)
        refresh()
    }

    private fun perform(writing: Boolean = false, block: suspend () -> String) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            val result = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update { it.copy(version = null, groups = emptyList()) }
                describe(e) + if (writing) "。请刷新核实结果，勿重复提交。" else ""
            }
            mutable.update { it.copy(busy = false, message = result) }
        }
    }

    fun refresh() = perform {
        val version = controller.version()
        val groups = controller.groups()
        mutable.update { it.copy(version = version, groups = groups) }
        ""
    }

    fun choose(group: Group, node: String) {
        if (group !in state.value.groups || node !in group.choices || node == group.current) return
        perform(writing = true) {
            controller.select(group.name, node)
            val groups = controller.groups()
            mutable.update { it.copy(groups = groups) }
            if (groups.any { it.name == group.name && it.current == node }) "已切换节点"
            else "已提交，但控制器尚未确认选择，请刷新"
        }
    }

    fun upgrade(target: Update) {
        val previous = state.value.version ?: return
        perform(writing = true) {
            controller.upgrade(target)
            if (target == Update.PANEL) return@perform "控制器已确认面板更新"
            mutable.update { it.copy(message = "核心正在重启，等待新版本…", version = null, groups = emptyList()) }
            // Only re-read the version. Never retry the upgrade after a disconnect.
            repeat(8) {
                delay(1500)
                val current = try {
                    controller.version()
                } catch (e: ApiError) {
                    throw e
                } catch (_: IOException) {
                    return@repeat
                }
                if (current != previous) {
                    val groups = controller.groups()
                    mutable.update { it.copy(version = current, groups = groups) }
                    return@perform "核心已更新：$previous → $current"
                }
            }
            "控制器已接受更新，但尚未确认新版本，请稍后刷新"
        }
    }

    fun startLogs() {
        if (stream?.isActive == true) return
        stream = viewModelScope.launch {
            mutable.update { it.copy(logStatus = "等待实时日志 · 最多保留 200 条") }
            try {
                controller.logs().collect { line ->
                    mutable.update { it.copy(logs = (it.logs + line).takeLast(200), logStatus = "实时 · 最新在前") }
                }
                mutable.update { it.copy(logStatus = "日志流已结束，可重新连接") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update { it.copy(logStatus = describe(e)) }
            }
        }
    }

    fun stopLogs() {
        stream?.cancel()
        stream = null
    }

    private fun describe(e: Exception) = when (e) {
        is ApiError -> when (e.code) {
            401, 403 -> "鉴权失败，请设置控制器密钥"
            404 -> "控制器未找到该接口或代理组"
            else -> "控制器请求失败 · HTTP ${e.code}"
        }
        is JSONException -> "控制器响应格式不匹配"
        is SocketTimeoutException -> "控制器响应超时"
        is IOException -> "无法连接本机控制器或连接已中断"
        is IllegalArgumentException -> "无效的请求参数"
        else -> throw e
    }
}
