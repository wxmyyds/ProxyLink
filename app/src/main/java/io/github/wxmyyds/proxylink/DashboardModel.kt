package io.github.wxmyyds.proxylink

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONException

internal enum class Feed { OVERVIEW, LOGS }

internal data class Dashboard(
    val version: String? = null,
    val session: Long = 0,
    val groups: List<Group> = emptyList(),
    val nodes: Map<String, Node> = emptyMap(),
    val busy: Boolean = false,
    val updating: Update? = null,
    val message: String = "",
    val traffic: List<Traffic> = emptyList(),
    val resources: List<Resources> = emptyList(),
    val resourcesError: String? = null,
    val paths: Map<Route, Int> = emptyMap(),
    val history: Map<Route, Totals> = emptyMap(),
    val subscriptions: List<SubscriptionUsage>? = null,
    val subscriptionError: String? = null,
    val network: LocalNetwork? = null,
    val trafficError: String? = null,
    val logs: List<LogEntry> = emptyList(),
    val logError: String? = null,
)

internal interface DashboardActions {
    fun connect(secret: String)
    fun refresh()
    fun choose(group: Group, node: String)
    fun upgrade(target: Update)
    fun observe(feed: Feed?)
    fun clearLogs()
}

internal class DashboardModel(application: Application) : AndroidViewModel(application), DashboardActions {
    private val mutable = MutableStateFlow(Dashboard())
    val state = mutable.asStateFlow()
    private var controller = Controller("")
    private var stream: Job? = null
    private var gauges: Job? = null
    private var metadata: Job? = null

    init { refresh() }

    override fun connect(secret: String) {
        if (state.value.busy) return
        if (secret.any { it !in '!'..'~' }) {
            mutable.update { it.copy(message = "密钥不能包含空格、换行或非 ASCII 字符") }
            return
        }
        observe(null)
        metadata?.cancel()
        mutable.value = Dashboard(session = state.value.session + 1)
        controller = Controller(secret)
        refresh()
    }

    private fun perform(writing: Boolean = false, update: Update? = null, block: suspend () -> String) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, updating = update, message = "") }
        viewModelScope.launch {
            val result = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                observe(null)
                metadata?.cancel()
                mutable.update { it.copy(version = null, groups = emptyList(), nodes = emptyMap()) }
                describe(e) + if (writing) "。请刷新核实结果，勿重复提交。" else ""
            }
            mutable.update { it.copy(busy = false, updating = null, message = result) }
        }
    }

    private suspend fun loadGroups(version: String) {
        metadata?.cancel()
        val proxies = controller.proxies()
        mutable.update { it.copy(version = version, groups = proxies.groups, nodes = proxies.nodes,
            subscriptions = null, subscriptionError = null) }
        // Providers can report a quota even when /proxies already includes every node.
        metadata = viewModelScope.launch {
            val snapshot = optional { controller.providers() }
            currentCoroutineContext().ensureActive()
            mutable.update {
                if (snapshot == null) it.copy(subscriptionError = "订阅用量读取失败，请刷新")
                else it.copy(nodes = snapshot.nodes + it.nodes, subscriptions = snapshot.usage)
            }
        }
    }

    override fun refresh() = perform {
        loadGroups(controller.version())
        ""
    }

    override fun choose(group: Group, node: String) {
        if (!group.manual || group !in state.value.groups || node !in group.choices || node == group.current) return
        perform(writing = true) {
            controller.select(group.name, node)
            val proxies = controller.proxies()
            mutable.update { it.copy(groups = proxies.groups, nodes = it.nodes + proxies.nodes) }
            if (proxies.groups.any { it.name == group.name && it.current == node }) "已切换节点"
            else "已提交，但控制器尚未确认选择，请刷新"
        }
    }

    override fun upgrade(target: Update) {
        val previous = state.value.version ?: return
        perform(writing = true, update = target) {
            controller.upgrade(target)
            if (target == Update.PANEL) return@perform "控制器已确认面板更新"
            observe(null)
            metadata?.cancel()
            mutable.update { it.copy(message = "核心正在重启，等待新版本…", version = null,
                groups = emptyList(), nodes = emptyMap()) }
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
                    loadGroups(current)
                    return@perform "核心已更新：$previous → $current"
                }
            }
            "控制器已接受更新，但尚未确认新版本，请稍后刷新"
        }
    }

    override fun observe(feed: Feed?) {
        stream?.cancel()
        gauges?.cancel()
        if (feed != Feed.OVERVIEW) mutable.update { it.copy(network = null, paths = emptyMap(), history = emptyMap()) }
        if (feed == null || state.value.version == null) return
        if (feed == Feed.OVERVIEW) {
            mutable.update { it.copy(traffic = emptyList(), trafficError = null,
                resources = emptyList(), resourcesError = null, paths = emptyMap(), history = emptyMap()) }
            gauges = viewModelScope.launch {
                launch {
                    while (true) {
                        val network = localNetwork(getApplication<Application>())
                        mutable.update { it.copy(network = network) }
                        delay(5000)
                    }
                }
                val history = ConnectionHistory()
                while (true) {
                    val snapshot = optional { controller.connections(history, state.value.nodes) }
                    currentCoroutineContext().ensureActive()
                    if (snapshot == null) {
                        mutable.update { it.copy(resources = emptyList(), paths = emptyMap(), resourcesError = "连接数据读取失败") }
                        break
                    }
                    mutable.update { it.copy(resources = (it.resources + snapshot.resources).takeLast(13),
                        paths = snapshot.paths, history = snapshot.history) }
                    delay(5000)
                }
            }
        } else {
            mutable.update { it.copy(logError = null) }
        }
        stream = viewModelScope.launch {
            val error = try {
                when (feed) {
                    Feed.OVERVIEW -> controller.traffic().collect { sample ->
                        mutable.update { it.copy(traffic = (it.traffic + sample).takeLast(61)) }
                    }
                    Feed.LOGS -> controller.logs().collect { entry ->
                        mutable.update { it.copy(logs = (it.logs + entry).takeLast(200)) }
                    }
                }
                "数据流已结束"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                describe(e)
            }
            currentCoroutineContext().ensureActive()
            when (feed) {
                Feed.OVERVIEW -> mutable.update { it.copy(trafficError = error, traffic = emptyList()) }
                Feed.LOGS -> mutable.update { it.copy(logError = error) }
            }
        }
    }

    override fun clearLogs() = mutable.update { it.copy(logs = emptyList()) }

    private suspend fun <T> optional(read: suspend () -> T): T? = try {
        read()
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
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
