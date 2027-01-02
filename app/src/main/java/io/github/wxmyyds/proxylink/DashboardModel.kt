package io.github.wxmyyds.proxylink

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import org.json.JSONException

internal enum class Feed { OVERVIEW, LOGS }

internal data class Dashboard(
    val version: String? = null,
    val session: Long = 0,
    val streamGeneration: Long = 0,
    val backend: Backend = Backend(),
    val hasSecret: Boolean = false,
    val backendReadError: Boolean = false,
    val routing: RoutingInfo? = null,
    val appearance: Appearance = Appearance(),
    val groupsError: String? = null,
    val groups: List<Group> = emptyList(),
    val nodes: Map<String, Node> = emptyMap(),
    val proxyTesting: ProxyTestState = ProxyTestState(),
    val busy: Boolean = false,
    val updating: Update? = null,
    val restarting: Boolean = false,
    val hotspot: HotspotState = HotspotState(),
    val hasSu: Boolean = false,
    val rules: RulePageState? = null,
    val editor: SubscriptionDraft? = null,
    val subscriptionNotice: String? = null,
    val updatingProvider: String? = null,
    val message: String = "",
    val traffic: List<Traffic> = emptyList(),
    val resources: List<Resources> = emptyList(),
    val connections: ConnectionSnapshot = ConnectionSnapshot(),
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
    val moduleBlocker get() = when {
        !hasSu -> "需要在 KernelSU 中预先授予 SU 权限，然后重新启动应用"
        backendReadError || !backend.localMihomo -> "仅支持本机 ProxyLink 模块的 Mihomo 后端"
        else -> null
    }
    // The placeholder endpoint left by a failed settings read is not a saved selection.
    fun needsExplicitReset(endpoint: Backend?, secret: String?) =
        backendReadError && !hasSecret && endpoint == backend && secret.isNullOrEmpty()

    val canAddSubscription get() = moduleBlocker == null && !busy && editor?.saving != true

    // A failed read is not an empty archive. Explicit clearing lets the user recover persistence.
    val canClearHistory get() = history.rows.isNotEmpty() || historyUnreadable
}

internal interface DashboardActions {
    // null keeps the saved credential for this exact endpoint; an empty string removes it.
    fun connect(backend: Backend, secret: String?, resetUnreadable: Boolean = false)
    fun setAppearance(value: Appearance)
    fun refresh()
    fun choose(group: Group, node: String)
    fun setRoutingMode(mode: RoutingMode)
    fun testProxies(target: ProxyTarget)
    fun stopProxyTests()
    fun restartBackend()
    fun saveHotspot(subnet: String)
    fun openSubscription(draft: SubscriptionDraft = SubscriptionDraft())
    fun editSubscription(name: String, url: String)
    fun dismissSubscription()
    fun rules(action: RuleAction)
    fun saveSubscription()
    fun updateSubscription(provider: ProxyProvider)
    fun upgrade(target: Update)
    fun observe(feed: Feed?)
    fun clearLogs()
    fun closeConnections(session: Long, targets: Set<ConnectionTarget>)
    fun trackConnections(enabled: Boolean)
    fun trackNetwork(enabled: Boolean)
    fun stopNetwork()
    fun configureHistory(group: Dimension, interval: Cleanup)
    fun sortHistory(sort: HistorySort, descending: Boolean)
    fun clearHistory()
    fun network(request: NetworkRequest)
}

private val networkSession = NetworkSession()

internal class DashboardModel(application: Application) : AndroidViewModel(application), DashboardActions {
    private val settings = ClientSettings(application)
    private val hotspot = HotspotSettings(application)
    private val module = ModuleController(application)
    private var ruleRead: Job? = null
    private val mutable = MutableStateFlow(Dashboard(busy = true, appearance = settings.appearance,
        hotspot = HotspotState(hotspot.subnet)))
    val state = mutable.asStateFlow()
    private lateinit var controller: Controller
    private var stream: Job? = null
    private var memory: Job? = null
    private var connections: Job? = null
    private var tracker = ConnectionTracker()
    private var metadata: Job? = null
    private val proxyTests = ProxyTests(mutable)
    private val checks = NetworkChecks(networkSession)
    private var observing: Feed? = null
    private val historyDirectory = application.noBackupFilesDir
    private lateinit var historyStore: HistoryStore
    private var history: ConnectionHistory? = null

    init {
        viewModelScope.launch { checks.state.collect { value -> mutable.update { it.copy(network = value) } } }
        viewModelScope.launch {
            val granted = withContext(Dispatchers.IO) { ModuleController.preauthorized }
            mutable.update { it.copy(hasSu = granted) }
        }
        viewModelScope.launch {
            HotspotService.connection.collect {
                val result = withContext(Dispatchers.IO) { hotspot.publish() }
                mutable.update { current -> if (current.hotspot.saving || result.subnet != current.hotspot.subnet)
                    current else current.copy(hotspot = result) }
            }
        }
        restoreBackend()
    }

    override fun saveHotspot(subnet: String) {
        if (state.value.hotspot.saving || (subnet.isNotEmpty() && hotspotGateway(subnet) == null)) return
        mutable.update { it.copy(hotspot = it.hotspot.copy(saving = true, failed = false, message = "")) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { hotspot.save(subnet) }
            mutable.update { it.copy(hotspot = result) }
        }
    }

    override fun setAppearance(value: Appearance) {
        settings.appearance = value
        mutable.update { it.copy(appearance = value) }
    }

    private fun restoreBackend() {
        mutable.update { it.copy(busy = true, message = "正在加载后端…") }
        viewModelScope.launch {
            var endpoint: Backend? = null
            try {
                val backend = withContext(Dispatchers.IO) { settings.loadBackend() }
                endpoint = backend
                val secret = withContext(Dispatchers.IO) { settings.loadSecret(backend) }
                startSession(backend, secret)
            } catch (_: IOException) {
                mutable.update { it.copy(busy = false, backendReadError = true, backend = endpoint ?: it.backend,
                    hasSecret = endpoint != null,
                    message = if (endpoint == null) "后端设置读取失败，请重试或明确重置后保存"
                        else "密钥读取失败，请重试或重新输入密钥") }
            }
        }
    }

    override fun connect(backend: Backend, secret: String?, resetUnreadable: Boolean) {
        val current = state.value
        if (!resetUnreadable && current.needsExplicitReset(backend, secret)) return
        if (current.busy || (secret == null && (current.backendReadError || backend != current.backend || !current.hasSecret))) return
        if (secret != null && !validControllerSecret(secret)) return
        mutable.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            val credential = try {
                withContext(Dispatchers.IO) {
                    if (secret == null) settings.loadSecret(backend)
                    else secret.also { settings.saveBackend(backend, it) }
                }
            } catch (_: IOException) {
                mutable.update { it.copy(busy = false, message = "后端设置保存失败，请检查密钥后重试") }
                return@launch
            }
            startSession(backend, credential)
        }
    }

    private fun startSession(backend: Backend, secret: String) {
        disconnect()
        history = null
        tracker = ConnectionTracker()
        historyStore = HistoryStore(historyDirectory, backend)
        controller = Controller(backend, secret)
        mutable.update { Dashboard(session = it.session + 1, backend = backend, hasSecret = secret.isNotEmpty(),
            appearance = it.appearance, network = checks.state.value, hotspot = it.hotspot,
            hasSu = it.hasSu, editor = it.editor) }
        refresh()
    }

    private fun perform(
        writing: Boolean = false, update: Update? = null, provider: String? = null,
        restarting: Boolean = false, block: suspend () -> String,
    ) {
        if (state.value.busy) return
        proxyTests.stop(clearReport = true)
        mutable.update { it.copy(busy = true, updating = update, updatingProvider = provider, restarting = restarting,
            message = "") }
        viewModelScope.launch {
            val result = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed write says nothing about the health of the other controller routes.
                if (!writing) disconnect()
                val rejected = e is ApiError && e.code in 400..499
                describe(e) + if (writing && !rejected) "。请刷新核实结果，勿重复提交。" else ""
            }
            mutable.update { it.copy(busy = false, updating = null, updatingProvider = null, restarting = false, message = result) }
        }
    }

    private fun disconnect(message: String = "") {
        rules(RuleAction.Leave)
        observe(null)
        trackConnections(false)
        metadata?.cancel()
        mutable.update { it.copy(message = message, version = null, routing = null, streamGeneration = it.streamGeneration + 1,
            groups = emptyList(), groupsError = null, nodes = emptyMap(), subscriptions = null, subscriptionError = null) }
    }

    private suspend fun loadGroups(version: String): String? {
        metadata?.cancel()
        val mode = optional { controller.mode() }
        val proxies = optional { controller.proxies() }
        val error = if (proxies == null) "代理组读取失败，请到「设置 → 后端」重新连接" else null
        mutable.update { it.copy(version = version, routing = mode, groupsError = error,
            groups = proxies?.groups.orEmpty(), nodes = proxies?.nodes.orEmpty(),
            subscriptions = if (it.backend.mihomo) null else emptyList(), subscriptionError = null) }
        if (!state.value.backend.mihomo) return error
        // Providers can report a quota even when /proxies already includes every node.
        metadata = viewModelScope.launch {
            val snapshot = optional { controller.providers() }
            currentCoroutineContext().ensureActive()
            mutable.update {
                if (snapshot == null) it.copy(subscriptionError = "订阅读取失败，请到「设置 → 后端」重新连接")
                else it.copy(nodes = snapshot.nodes + it.nodes, subscriptions = snapshot.subscriptions)
            }
        }
        return error
    }

    // KernelSU actions happen outside this activity. Check the local session again on return,
    // even if the last cached version claimed the service was still running.
    fun recheckLocalBackend() {
        val current = state.value
        if (current.busy || current.editor != null || current.backendReadError || !current.backend.localMihomo) return
        refresh()
    }

    override fun refresh() {
        if (state.value.busy) return
        if (state.value.backendReadError) return restoreBackend()
        perform {
            loadGroups(controller.version()).orEmpty()
        }
    }

    override fun choose(group: Group, node: String) {
        if (!group.manual || group !in state.value.groups || node !in group.choices || node == group.current) return
        perform(writing = true) {
            controller.select(group.name, node)
            val proxies = optional { controller.proxies() }
                ?: return@perform "节点选择已提交，回读失败，请到「设置 → 后端」重新连接"
            mutable.update { it.copy(groups = proxies.groups, groupsError = null,
                nodes = it.nodes.filterValues { node -> node.provider != null } + proxies.nodes) }
            if (proxies.groups.any { it.name == group.name && it.current == node }) "已切换节点"
            else "已提交，但控制器尚未确认选择，请刷新"
        }
    }

    override fun setRoutingMode(mode: RoutingMode) {
        val routing = state.value.routing ?: return
        if (routing.current == mode || mode !in routing.available) return
        perform(writing = true) {
            controller.setMode(mode)
            val confirmed = optional { controller.mode() }
            mutable.update { it.copy(routing = confirmed) }
            if (confirmed == null) return@perform "模式已提交，回读失败，请到「设置 → 后端」重新连接"
            if (confirmed.current == mode) "已切换为${mode.label}模式"
            else "已提交，但控制器确认的模式为${confirmed.current?.label ?: "自定义"}"
        }
    }

    override fun testProxies(target: ProxyTarget) {
        proxyTests.start(viewModelScope, target, metadata) { name, provider -> controller.delay(name, provider) }
    }

    override fun stopProxyTests() = proxyTests.stop()

    override fun openSubscription(draft: SubscriptionDraft) {
        val current = state.value
        if (current.editor != null && current.editor != SubscriptionDraft()) return
        if (!draft.external && !current.canAddSubscription) return
        mutable.update { it.copy(editor = draft, subscriptionNotice = null) }
    }

    override fun editSubscription(name: String, url: String) {
        val draft = state.value.editor ?: return
        if (draft.saving || name.length > 256 || url.length > 8192) return
        mutable.update { it.copy(editor = draft.copy(name = name, url = url, error = null)) }
    }

    override fun dismissSubscription() {
        if (state.value.editor?.saving != true) mutable.update { it.copy(editor = null) }
    }

    override fun rules(action: RuleAction) {
        val state = state.value
        val page = state.rules
        if (action == RuleAction.Leave) {
            ruleRead?.cancel()
            ruleRead = null
            if (page != null && !page.saving) mutable.update { it.copy(rules = null) }
            return
        }
        if (!state.backend.mihomo || state.version == null || page?.saving == true) return
        fun show(next: RulePageState) = mutable.update { it.copy(rules = next) }
        if (action == RuleAction.Open || action == RuleAction.Refresh || action == RuleAction.Edit) {
            if (action == RuleAction.Open && page != null || page?.loading == true || page?.draft != null) return
            val edit = action == RuleAction.Edit
            if (edit && (state.moduleBlocker != null || page?.canEdit != true || state.busy)) return
            val loading = RulePageState(running = page?.running, loading = true)
            show(loading)
            val api = controller
            ruleRead = viewModelScope.launch {
                val result = try {
                    val file = if (edit) module.readRules(state.backend.port) else null
                    val live = api.rules()
                    when {
                        file == null -> RulePageState(live)
                        !live.matchesLines(file.lines) -> RulePageState(live,
                            error = "文件与运行规则不一致，或存在无法核对的规则，未进入编辑")
                        else -> RulePageState(live, RuleDraft(file, file.lines.mapIndexed { i, line ->
                            DraftRule(i, line, live[i].disabled == true)
                        }))
                    }
                } catch (e: WriteRejected) {
                    RulePageState(page?.running, error = ruleStorageError(e.status))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    RulePageState(error = describe(e))
                }
                currentCoroutineContext().ensureActive()
                if (mutable.value.rules === loading) show(result)
            }
            return
        }
        val draft = page?.draft ?: return
        if (action == RuleAction.Cancel) {
            show(RulePageState(page.running))
            return
        }
        if (state.moduleBlocker != null || state.busy || state.editor != null) return
        if (action != RuleAction.Save) {
            show(page.copy(draft = draft.update(action), error = null))
            return
        }
        if (!page.dirty) return
        show(page.copy(saving = true, error = null))
        perform(writing = true) {
            val result = applyRules(page, controller) { revision, lines ->
                module.writeRules(state.backend.port, revision, lines)
            }
            show(result)
            if (result.error != null) return@perform ""
            if (draft.structural) {
                val warning = loadGroups(checkNotNull(state.version))
                if (warning != null) return@perform "规则已应用。$warning"
                "规则已保存并应用"
            } else "已应用临时状态，重载配置或重启后重置"
        }
    }

    override fun saveSubscription() {
        val current = state.value
        val draft = current.editor ?: return
        if (!current.canAddSubscription || !draft.validName || draft.address == null) return
        mutable.update { it.copy(editor = draft.copy(saving = true, error = null)) }
        viewModelScope.launch {
            val error = module.addSubscription(draft, current.backend.port)
            if (error != null) {
                mutable.update { it.copy(editor = draft.copy(error = error)) }
                return@launch
            }
            mutable.update { it.copy(editor = null, subscriptionNotice = "订阅已保存，启动或重启后端后生效。") }
            if (state.value.session == current.session) recheckLocalBackend()
        }
    }

    override fun updateSubscription(provider: ProxyProvider) {
        val key = provider.updateKey ?: return
        val current = state.value
        if (!current.backend.mihomo || current.version == null || provider !in current.subscriptions.orEmpty()) return
        perform(writing = true, provider = key) {
            try {
                controller.updateProvider(key)
            } catch (e: IOException) {
                // A failed provider download is not a controller disconnect. Keep the existing cards.
                return@perform when {
                    e is ApiError && e.code == 503 -> "订阅更新失败，请检查订阅来源"
                    e is ApiError && e.code == 404 -> "未找到该订阅，请到「设置 → 后端」重新连接"
                    else -> describe(e) + "。请刷新核实结果，勿重复提交。"
                }
            }
            // A 204 confirms the write. Replace the two related snapshots together, without a second PUT.
            val (providers, proxies) = optional { controller.providers() to controller.proxies() }
                ?: return@perform "订阅已更新，列表读取失败，请到「设置 → 后端」重新连接"
            currentCoroutineContext().ensureActive()
            mutable.update { it.copy(subscriptions = providers.subscriptions, subscriptionError = null,
                groups = proxies.groups, groupsError = null, nodes = providers.nodes + proxies.nodes) }
            "订阅已更新"
        }
    }

    override fun restartBackend() {
        val current = state.value
        if (!current.backend.mihomo || current.version == null || current.editor != null) return
        perform(writing = true, restarting = true) {
            try {
                controller.restart()
            } catch (e: ApiError) {
                return@perform if (e.code == 404 || e.code == 405) "当前后端不支持重启"
                    else "重启请求失败：" + describe(e)
            }
            awaitBackend()
        }
    }

    override fun upgrade(target: Update) {
        if (target !in state.value.backend.updates) return
        val previous = state.value.version ?: return
        perform(writing = true, update = target) {
            controller.upgrade(target)
            if (target == Update.PANEL) "控制器已确认面板安装或更新" else awaitBackend(previous)
        }
    }

    // Both POSTs are one-shot. Only an upgrade requires a version change after the exec.
    private suspend fun awaitBackend(previous: String? = null): String {
        disconnect(if (previous == null) "重启已受理，等待后端恢复…" else "核心正在重启，等待新版本…")
        repeat(8) {
            delay(1500)
            val version = try {
                controller.version()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is IOException && e !is BackendMismatch && (e !is ApiError || e.code in 500..599)) return@repeat
                val message = if (previous == null) "重启已受理，无法确认后端恢复：" else "更新已受理，新版本未确认："
                return message + describe(e)
            }
            if (version == previous) return@repeat
            val result = if (previous == null) "重启已受理，后端已响应：$version" else "核心已更新：$previous → $version"
            mutable.update { it.copy(version = version, message = "") }
            val error = loadGroups(version)
            return if (error == null) result else "$result；$error"
        }
        return if (previous == null) "重启已受理，但尚未确认后端恢复，请稍后重试连接"
            else "控制器已接受更新，但尚未确认新版本，请稍后刷新"
    }

    // Keep observing closed connections across tabs, but never in the background.
    override fun trackConnections(enabled: Boolean) {
        connections?.cancel()
        connections = null
        tracker.interrupt()
        history?.interrupt()
        if (!enabled || state.value.version == null) {
            saveHistory()
            mutable.update { it.copy(resources = emptyList(), connections = it.connections.copy(active = emptyList(), time = 0),
                history = HistoryView(), historyLoading = false,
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
                var expected = 0L
                controller.connections().collect { frame ->
                    currentCoroutineContext().ensureActive()
                    if (frame.sequence != expected) {
                        tracker.interrupt()
                        book.interrupt()
                    }
                    expected = frame.sequence + 1
                    val snapshot = tracker.update(frame)
                    book.update(frame, snapshot.time)
                    val resources = Resources(frame.active.size, frame.upload, frame.download)
                    val view = if (observing == Feed.OVERVIEW) book.view() else state.value.history
                    mutable.update { it.copy(connections = snapshot, resources = (it.resources + resources).takeLast(62),
                        history = view) }
                }
            }
            flush.cancel()
            currentCoroutineContext().ensureActive()
            saveHistory()
            tracker.interrupt()
            book.interrupt()
            mutable.update { it.copy(resources = emptyList(), resourcesError = error, history = book.view(),
                connections = it.connections.copy(active = emptyList(), time = 0)) }
        }
    }

    override fun closeConnections(session: Long, targets: Set<ConnectionTarget>) {
        val current = state.value
        if (current.busy || current.session != session || current.version == null || targets.isEmpty()) return
        perform(writing = true) {
            var sent = 0
            for (target in targets) {
                val latest = state.value
                if (latest.session != session || latest.connections.time == 0L) break
                if (target !in latest.connections.liveTargets) continue
                try {
                    controller.closeConnection(target.id)
                    sent++
                } catch (_: IOException) {
                    return@perform "已提交 $sent 条，后续断开失败，请核对列表"
                }
            }
            "已提交断开 $sent 条连接，请以实时列表为准"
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

    override fun stopNetwork() {
        checks.stop()
        proxyTests.stop()
    }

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
            mutable.update { it.copy(traffic = emptyList(), trafficError = null, memory = null, memoryError = null,
                history = history?.view() ?: it.history) }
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
            401, 403 -> "鉴权失败，请检查后端密钥"
            404 -> "控制器未找到该接口或代理组"
            else -> "控制器请求失败 · HTTP ${e.code}"
        }
        is JSONException -> "控制器响应格式不匹配"
        is SocketTimeoutException -> "控制器响应超时"
        is BackendMismatch -> "后端类型与服务不符，请检查后端类型"
        is javax.net.ssl.SSLException -> "HTTPS 连接失败，请检查主机和证书"
        is IOException -> "无法连接后端或连接已中断"
        is IllegalArgumentException -> "无效的请求参数"
        else -> throw e
    }
}
