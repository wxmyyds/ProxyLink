package io.github.wxmyyds.proxylink

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import org.json.JSONException

internal enum class Feed { OVERVIEW, LOGS }

internal data class ProxyTestState(
    val testingNodes: Set<String> = emptySet(),
    val testingGroups: Set<String> = emptySet(),
    val testingAll: Boolean = false,
    val failedNodes: Set<String> = emptySet(),
    val completed: Int = 0,
    val total: Int = 0,
    val error: String? = null,
) {
    val running get() = testingAll || testingGroups.isNotEmpty() || testingNodes.isNotEmpty()
}

internal data class Dashboard(
    val version: String? = null,
    val session: Long = 0,
    val port: Int = DEFAULT_PORT,
    val appearance: Appearance = Appearance(),
    val routingMode: RoutingMode? = null,
    val groups: List<Group> = emptyList(),
    val nodes: Map<String, Node> = emptyMap(),
    val proxyTesting: ProxyTestState = ProxyTestState(),
    val busy: Boolean = false,
    val updating: Update? = null,
    val message: String = "",
    val traffic: List<Traffic> = emptyList(),
    val resources: List<Resources> = emptyList(),
    val resourcesError: String? = null,
    val history: HistoryView = HistoryView(),
    val historyError: String? = null,
    val historyLoading: Boolean = false,
    val historyUnreadable: Boolean = false,
    val memory: Long? = null,
    val memoryError: String? = null,
    val subscriptions: List<ProxyProvider>? = null,
    val subscriptionError: String? = null,
    val network: NetworkState = NetworkState(),
    val trafficError: String? = null,
    val logs: List<LogEntry> = emptyList(),
    val logError: String? = null,
) {
    // A failed read is not an empty archive. Explicit clearing lets the user recover persistence.
    val canClearHistory get() = history.rows.isNotEmpty() || historyUnreadable
}

internal interface DashboardActions {
    fun connect(port: Int, secret: String)
    fun setAppearance(value: Appearance)
    fun refresh()
    fun choose(group: Group, node: String)
    fun setRoutingMode(mode: RoutingMode)
    fun testAllProxies()
    fun testProxyGroup(group: Group)
    fun testProxyNode(name: String)
    fun upgrade(target: Update)
    fun observe(feed: Feed?)
    fun clearLogs()
    fun trackConnections(enabled: Boolean)
    fun trackNetwork(enabled: Boolean)
    fun stopNetwork()
    fun configureHistory(group: Dimension, interval: Cleanup)
    fun sortHistory(sort: HistorySort, descending: Boolean)
    fun clearHistory()
    fun network(request: NetworkRequest)
}

private val latencySession = LatencySession()

internal class DashboardModel(application: Application) : AndroidViewModel(application), DashboardActions {
    private val settings = ClientSettings(application)
    private val mutable = MutableStateFlow(Dashboard(port = settings.port, appearance = settings.appearance))
    val state = mutable.asStateFlow()
    private var controller = Controller("", state.value.port)
    private var stream: Job? = null
    private var memory: Job? = null
    private var connections: Job? = null
    private var metadata: Job? = null
    private var proxyTestJob: Job? = null
    private val checks = NetworkChecks(latencySession)
    private var observing: Feed? = null
    private val historyDirectory = application.noBackupFilesDir
    private var historyStore = HistoryStore(historyDirectory, state.value.port)
    private var history: ConnectionHistory? = null

    init {
        viewModelScope.launch { checks.state.collect { value -> mutable.update { it.copy(network = value) } } }
        refresh()
    }

    override fun setAppearance(value: Appearance) {
        settings.appearance = value
        mutable.update { it.copy(appearance = value) }
    }

    override fun connect(port: Int, secret: String) {
        if (state.value.busy) return
        if (port !in CONTROLLER_PORTS) {
            mutable.update { it.copy(message = "控制器端口应为 1–65535") }
            return
        }
        if (!validControllerSecret(secret)) {
            mutable.update { it.copy(message = "密钥不能包含空格、换行或非 ASCII 字符") }
            return
        }
        observe(null)
        trackConnections(false)
        history = null
        metadata?.cancel()
        proxyTestJob?.cancel()
        proxyTestJob = null
        if (port != state.value.port) {
            settings.port = port
            historyStore = HistoryStore(historyDirectory, port)
        }
        controller = Controller(secret, port)
        mutable.update { Dashboard(session = it.session + 1, port = port, appearance = it.appearance,
            network = checks.state.value) }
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
                trackConnections(false)
                metadata?.cancel()
                mutable.update { it.copy(version = null, routingMode = null, groups = emptyList(), nodes = emptyMap(),
                proxyTesting = ProxyTestState()) }
                describe(e) + if (writing) "。请刷新核实结果，勿重复提交。" else ""
            }
            mutable.update { it.copy(busy = false, updating = null, message = result) }
        }
    }

    private suspend fun loadGroups(version: String) {
        metadata?.cancel()
        val mode = controller.mode()
        val proxies = controller.proxies()
        mutable.update { it.copy(version = version, routingMode = mode, groups = proxies.groups, nodes = proxies.nodes,
            proxyTesting = ProxyTestState(), subscriptions = null, subscriptionError = null) }
        // Providers can report a quota even when /proxies already includes every node.
        metadata = viewModelScope.launch {
            val snapshot = optional { controller.providers() }
            currentCoroutineContext().ensureActive()
            mutable.update {
                if (snapshot == null) it.copy(subscriptionError = "订阅读取失败，请刷新")
                else it.copy(nodes = snapshot.nodes + it.nodes, subscriptions = snapshot.subscriptions)
            }
        }
    }

    override fun refresh() {
        proxyTestJob?.cancel()
        proxyTestJob = null
        mutable.update { it.copy(proxyTesting = ProxyTestState()) }
        perform {
            loadGroups(controller.version())
            ""
        }
    }

    override fun choose(group: Group, node: String) {
        if (!group.manual || group !in state.value.groups || node !in group.choices || node == group.current) return
        proxyTestJob?.cancel()
        proxyTestJob = null
        mutable.update { it.copy(proxyTesting = ProxyTestState()) }
        perform(writing = true) {
            controller.select(group.name, node)
            val proxies = controller.proxies()
            mutable.update { it.copy(groups = proxies.groups, nodes = it.nodes + proxies.nodes) }
            if (proxies.groups.any { it.name == group.name && it.current == node }) "已切换节点"
            else "已提交，但控制器尚未确认选择，请刷新"
        }
    }

    override fun setRoutingMode(mode: RoutingMode) {
        if (state.value.busy || state.value.routingMode == mode) return
        perform(writing = true) {
            controller.setMode(mode)
            val confirmed = controller.mode()
            mutable.update { it.copy(routingMode = confirmed) }
            if (confirmed == mode) "已切换为${mode.label}模式"
            else "已提交，但控制器确认的模式为${confirmed.label}"
        }
    }

    private fun proxyNames(groups: List<Group>): List<String> = groups.flatMap { it.choices }
        .filter { it.isNotBlank() }.distinct()

    private fun startProxyTest(all: Boolean, group: Group?, names: List<String>) {
        if (state.value.busy || proxyTestJob?.isActive == true) return
        val targets = names.distinct()
        if (targets.isEmpty()) return
        val groupName = group?.name
        proxyTestJob = viewModelScope.launch {
            mutable.update { it.copy(proxyTesting = ProxyTestState(
                testingNodes = targets.toSet(), testingGroups = groupName?.let(::setOf).orEmpty(),
                testingAll = all, total = targets.size)) }
            var completed = 0
            val failed = mutableSetOf<String>()
            try {
                for (name in targets) {
                    currentCoroutineContext().ensureActive()
                    try {
                        val latency = controller.delay(name)
                        mutable.update { dashboard ->
                            val node = dashboard.nodes[name]
                            dashboard.copy(nodes = if (node == null) dashboard.nodes
                                else dashboard.nodes + (name to node.copy(delayMs = latency, unavailable = false)))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed += name
                    }
                    completed++
                    mutable.update { it.copy(proxyTesting = it.proxyTesting.copy(
                        failedNodes = failed.toSet(), completed = completed)) }
                }
                val message = if (failed.isEmpty()) "测速完成：${targets.size} 个节点"
                    else "测速完成：${targets.size - failed.size}/${targets.size} 个节点"
                mutable.update { it.copy(proxyTesting = it.proxyTesting.copy(
                    testingNodes = emptySet(), testingGroups = emptySet(), testingAll = false,
                    failedNodes = failed.toSet(), completed = targets.size, error = message)) }
            } finally {
                if (currentCoroutineContext().isActive) proxyTestJob = null
            }
        }
    }

    override fun testAllProxies() {
        val groups = state.value.groups
        val names = proxyNames(groups)
        startProxyTest(all = true, group = null, names = names)
    }

    override fun testProxyGroup(group: Group) {
        if (group !in state.value.groups) return
        startProxyTest(all = false, group = group, names = group.choices)
    }

    override fun testProxyNode(name: String) {
        if (name !in state.value.groups.flatMap { it.choices }) return
        startProxyTest(all = false, group = null, names = listOf(name))
    }

    override fun upgrade(target: Update) {
        val previous = state.value.version ?: return
        proxyTestJob?.cancel()
        proxyTestJob = null
        mutable.update { it.copy(proxyTesting = ProxyTestState()) }
        perform(writing = true, update = target) {
            controller.upgrade(target)
            if (target == Update.PANEL) return@perform "控制器已确认面板更新"
            observe(null)
            trackConnections(false)
            metadata?.cancel()
            mutable.update { it.copy(message = "核心正在重启，等待新版本…", version = null,
                routingMode = null, groups = emptyList(), nodes = emptyMap(), proxyTesting = ProxyTestState()) }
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

    // Keep observing closed connections across tabs, but never in the background.
    override fun trackConnections(enabled: Boolean) {
        connections?.cancel()
        connections = null
        if (!enabled || state.value.version == null) {
            saveHistory()
            mutable.update { it.copy(resources = emptyList(), history = HistoryView(), historyLoading = false,
                resourcesError = null) }
            return
        }
        mutable.update { it.copy(resourcesError = null, historyLoading = history == null) }
        connections = viewModelScope.launch {
            val book = history ?: loadHistory()
            currentCoroutineContext().ensureActive()
            history = book
            // Persisted preferences and totals are available even before the first WebSocket frame.
            mutable.update { it.copy(history = book.view(), historyLoading = false) }
            val flush = launch {
                while (true) {
                    delay(30_000)
                    saveHistory()
                }
            }
            val error = streamError {
                controller.connections().collect { frame ->
                    book.update(frame)
                    val resources = Resources(frame.active.size, frame.upload, frame.download)
                    val view = book.view()
                    mutable.update { it.copy(resources = (it.resources + resources).takeLast(62),
                        history = view) }
                }
            }
            flush.cancel()
            currentCoroutineContext().ensureActive()
            saveHistory()
            mutable.update { it.copy(resources = emptyList(), resourcesError = error) }
        }
    }

    private suspend fun loadHistory(): ConnectionHistory {
        return try {
            ConnectionHistory(historyStore.load())
        } catch (e: Exception) {
            if (e !is IOException && e !is JSONException && e !is IllegalArgumentException) throw e
            currentCoroutineContext().ensureActive()
            mutable.update { it.copy(historyUnreadable = true, historyError = "历史读取失败，仅在内存统计；清空后可恢复保存") }
            ConnectionHistory()
        }
    }

    override fun configureHistory(group: Dimension, interval: Cleanup) = changeHistory {
        configure(group, interval)
    }

    override fun sortHistory(sort: HistorySort, descending: Boolean) = changeHistory {
        sortBy(sort, descending)
    }

    private fun changeHistory(change: ConnectionHistory.() -> Unit) {
        val book = history ?: return
        book.change()
        mutable.update { it.copy(history = book.view()) }
        saveHistory()
    }

    override fun clearHistory() {
        val book = history ?: return
        if (!state.value.canClearHistory) return
        book.clear()
        mutable.update { it.copy(history = book.view(), historyUnreadable = false) }
        saveHistory()
    }

    private fun saveHistory() {
        val book = history ?: return
        if (!book.dirty || state.value.historyUnreadable) return
        val store = historyStore
        val archive = book.archive()
        book.markSaved()
        viewModelScope.launch {
            try {
                withContext(NonCancellable) { store.save(archive) }
                if (book === history) mutable.update { it.copy(historyError = null) }
            } catch (_: IOException) {
                book.markFailed()
                if (book === history) mutable.update { it.copy(historyError = "连接统计保存失败") }
            }
        }
    }

    override fun trackNetwork(enabled: Boolean) {
        if (enabled) checks.startOnce(viewModelScope) else checks.leaveOverview()
    }

    override fun stopNetwork() = checks.stop()

    override fun network(request: NetworkRequest) {
        if (observing == Feed.OVERVIEW && state.value.version != null) checks.start(viewModelScope, request)
    }

    private suspend fun streamError(block: suspend () -> Unit): String = try {
        block()
        "数据流已结束"
    } catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        "控制器响应超时"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        describe(e)
    }

    override fun observe(feed: Feed?) {
        stream?.cancel()
        memory?.cancel()
        observing = feed
        if (feed != Feed.OVERVIEW) {
            mutable.update { it.copy(memory = null, traffic = emptyList()) }
        }
        if (feed == null || state.value.version == null) return
        if (feed == Feed.OVERVIEW) {
            if (state.value.resourcesError != null) trackConnections(true)
            mutable.update { it.copy(traffic = emptyList(), trafficError = null, memory = null, memoryError = null) }
            memory = viewModelScope.launch {
                val error = streamError {
                    controller.memory().collect { value -> mutable.update { it.copy(memory = value) } }
                }
                currentCoroutineContext().ensureActive()
                mutable.update { it.copy(memory = null, memoryError = error) }
            }
        } else {
            mutable.update { it.copy(logError = null) }
        }
        stream = viewModelScope.launch {
            val error = streamError {
                when (feed) {
                    Feed.OVERVIEW -> controller.traffic().collect { sample ->
                        mutable.update { it.copy(traffic = (it.traffic + sample).takeLast(62)) }
                    }
                    Feed.LOGS -> controller.logs().collect { entry ->
                        mutable.update { it.copy(logs = (it.logs + entry).takeLast(200)) }
                    }
                }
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
