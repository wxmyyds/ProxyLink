package io.github.wxmyyds.proxylink

import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.timeout
import kotlin.time.Duration.Companion.seconds
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import org.json.JSONException
import org.json.JSONObject

internal data class Group(
    val name: String,
    val current: String,
    val choices: List<String>,
    val type: String = "Selector",
) {
    val manual get() = type == "Selector"
    fun availableCount(nodes: Map<String, Node>) = choices.count { nodes[it]?.available == true }
}

internal data class Node(
    val type: String, val delayMs: Int?, val unavailable: Boolean, val current: String,
    val provider: String? = null, val delayFailed: Boolean = false,
) {
    val available get() = !unavailable && !delayFailed && delayMs != null && delayMs > 0
}
internal data class Proxies(val groups: List<Group>, val nodes: Map<String, Node>)
internal data class Traffic(val up: Long, val down: Long, val upTotal: Long?, val downTotal: Long?)
internal data class Resources(val connections: Int, val upload: Long?, val download: Long?)
internal class LogEntry(val level: String, val message: String, val received: Long) {
    val key = next.incrementAndGet()
    private companion object { val next = java.util.concurrent.atomic.AtomicLong() }
}

internal enum class RoutingMode(val label: String) { RULE("规则"), DIRECT("直连"), GLOBAL("全局") }
internal enum class Update { PANEL, CORE }
internal class ApiError(val code: Int) : IOException()
internal class BackendMismatch : IOException()

// null current means a listed custom sing-box mode; a failed read has no RoutingInfo.
internal data class RoutingInfo(val current: RoutingMode?, val available: List<RoutingMode>)
internal const val DEFAULT_PORT = 9090
internal val CONTROLLER_PORTS = 1..65535

internal fun parseControllerPort(input: String): Int? = input
    .takeIf { it.length in 1..5 && it.all { digit -> digit in '0'..'9' } }
    ?.toIntOrNull()?.takeIf { it in CONTROLLER_PORTS }

internal fun validControllerSecret(secret: String) = secret.all { it in '!'..'~' }

internal class Controller(private val backend: Backend, private val secret: String) {
    init { require(validControllerSecret(secret)) }

    private fun validProxyName(name: String) = name.isNotEmpty() && name != "." && name != ".."

    private fun request(path: String, configure: HttpUrl.Builder.() -> Unit = {}): Request.Builder {
        val url = backend.base.newBuilder().addPathSegments(path)
        if (path == "logs") url.addQueryParameter("level", "info")
        url.configure()
        return Request.Builder().url(url.build()).apply {
            if (secret.isNotEmpty()) header("Authorization", "Bearer $secret")
        }
    }

    // Both finite responses and the log stream own one cancellable HTTP call.
    private fun <T> exchange(
        client: OkHttpClient,
        request: Request,
        expected: Int,
        read: (BufferedSource, (T) -> Unit) -> Unit,
    ): Flow<T> = callbackFlow {
        val pending = client.newCall(request)
        pending.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(e) }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    try {
                        if (it.code != expected) throw ApiError(it.code)
                        read(checkNotNull(it.body).source()) { item -> trySend(item) }
                        close()
                    } catch (e: IOException) {
                        close(e)
                    } catch (e: JSONException) {
                        close(e)
                    }
                }
            }
        })
        awaitClose { pending.cancel() }
    }

    private suspend fun <T> json(
        request: Request,
        client: OkHttpClient = http,
        decode: (JSONObject) -> T,
    ) = exchange<T>(client, request, 200) { source, send ->
        if (source.request(8L * 1024 * 1024)) throw IOException("Response too large")
        send(decode(JSONObject(source.readUtf8())))
    }.single()

    suspend fun version() = json(request("version").build()) {
        val version = (it.opt("version") as? String)?.takeIf { value -> value.isNotBlank() }
            ?: throw JSONException("Invalid version response")
        if (version.startsWith("sing-box ", ignoreCase = true) == backend.mihomo) throw BackendMismatch()
        version
    }

    // Android JSON parse errors can include the entire input, including unrelated config fields.
    private suspend fun <T : Any> readField(request: Request, key: String, decode: (Any?) -> T?): T {
        val value = try {
            json(request, singleAttempt) { decode(it.opt(key)) }
        } catch (_: JSONException) { null }
        return value ?: throw JSONException("Invalid $key response")
    }

    suspend fun mode(): RoutingInfo = try {
        json(request("configs").build(), singleAttempt) { config ->
            val mode = (config.opt("mode") as? String)?.takeIf { it.isNotBlank() }
                ?: throw JSONException("Invalid mode")
            val current = RoutingMode.entries.firstOrNull { it.name.equals(mode, ignoreCase = true) }
            val available = if (backend.mihomo) {
                if (current == null) throw JSONException("Unknown mode")
                RoutingMode.entries
            } else {
                val modes = config.getJSONArray("mode-list")
                fun listed(name: String) = (0 until modes.length()).any {
                    (modes.opt(it) as? String)?.equals(name, ignoreCase = true) == true
                }
                if (!listed(mode)) throw JSONException("Mode unavailable")
                RoutingMode.entries.filter { listed(it.name) }
            }
            RoutingInfo(current, available)
        }
    } catch (_: JSONException) { throw JSONException("Invalid mode response") }

    suspend fun setMode(mode: RoutingMode) {
        val body = JSONObject().put("mode", mode.name.lowercase()).toString().toRequestBody(jsonType)
        val patch = request("configs").patch(body).build()
        exchange<Unit>(singleAttempt, patch, 204) { _, send -> send(Unit) }.single()
    }

    suspend fun rules(): List<RunningRule> {
        require(backend.mihomo)
        return json(request("rules").build(), singleAttempt) { root ->
            val rules = root.getJSONArray("rules")
            List(rules.length()) { i ->
                val item = rules.getJSONObject(i)
                fun field(key: String) = item.opt(key) as? String ?: throw JSONException("Invalid rule")
                val index = item.opt("index")
                val disabled = item.optJSONObject("extra")?.opt("disabled") as? Boolean
                if (index != null && index != i) throw JSONException("Invalid rule index")
                RunningRule(field("type"), field("payload"), field("proxy"), disabled.takeIf { index == i })
            }
        }
    }

    suspend fun disableRules(changes: Map<Int, Boolean>) {
        require(backend.localMihomo && changes.isNotEmpty() && changes.keys.all { it >= 0 })
        val body = JSONObject().apply { changes.forEach { (index, disabled) -> put(index.toString(), disabled) } }
        val patch = request("rules/disable").patch(body.toString().toRequestBody(jsonType)).build()
        exchange<Unit>(singleAttempt, patch, 204) { _, send -> send(Unit) }.single()
    }

    suspend fun reloadRules() {
        require(backend.localMihomo)
        // An empty request selects the running core's default config. No path or YAML crosses HTTP.
        val put = request("configs").put("{}".toRequestBody(jsonType)).build()
        exchange<Unit>(updates, put, 204) { _, send -> send(Unit) }.single()
    }

    suspend fun updateProvider(key: String) {
        if (!backend.mihomo || !validProxyName(key) || !safeProviderName(key)) throw IOException("Invalid provider name")
        val put = request("providers/proxies") { addPathSegment(key) }
            .put(ByteArray(0).toRequestBody()).build()
        exchange<Unit>(updates, put, 204) { _, send -> send(Unit) }.single()
    }

    // Both routes dispatch to getProxyDelay. Do not retry a failed probe against another source.
    suspend fun delay(name: String, provider: String? = null): Int {
        if (!validProxyName(name)) throw IOException("Invalid proxy name")
        if (provider != null && (!backend.mihomo || !validProxyName(provider) || !safeProviderName(provider))) {
            throw IOException("Invalid provider name")
        }
        val get = request(if (provider == null) "proxies" else "providers/proxies") {
            if (provider != null) addPathSegment(provider)
            addPathSegment(name)
            addPathSegment(if (provider == null) "delay" else "healthcheck")
            addQueryParameter("url", "https://www.gstatic.com/generate_204")
            addQueryParameter("timeout", "5000")
        }.build()
        return readField(get, "delay") { value -> (value as? Int)?.takeIf { it in 1..65535 } }
    }

    private fun node(proxy: JSONObject): Node {
        val history = proxy.optJSONArray("history")
        val delay = history?.optJSONObject(history.length() - 1)?.optInt("delay", -1)
        return Node(
            proxy.optString("type"), delay?.takeIf { it > 0 },
            !proxy.optBoolean("alive", true) || delay == 0, proxy.optString("now"),
        )
    }

    suspend fun proxies() = json(request("proxies").build()) { root ->
        val proxies = root.getJSONObject("proxies")
        val nodes = mutableMapOf<String, Node>()
        val groups = proxies.keys().asSequence().mapNotNull { name ->
            val proxy = proxies.getJSONObject(name)
            val metadata = node(proxy)
            nodes[name] = metadata
            if (proxy.optBoolean("hidden") || metadata.type !in groupTypes) return@mapNotNull null
            val choices = if (metadata.type == "Selector") proxy.getJSONArray("all")
                else proxy.optJSONArray("all") ?: return@mapNotNull null
            val current = if (metadata.type == "Selector") proxy.getString("now") else metadata.current
            Group(name, current, List(choices.length()) { choices.getString(it) }.distinct(), metadata.type)
        }.toList()
        // GLOBAL.all usually reflects the configuration order; JSON object keys do not.
        val order = groups.find { it.name == "GLOBAL" }?.choices.orEmpty()
            .withIndex().associate { it.value to it.index }
        Proxies(groups.sortedWith(compareBy({ order[it.name] ?: Int.MAX_VALUE }, { it.name })), nodes)
    }

    // One snapshot supplies provider cards and optional proxy metadata. Never retain provider URLs.
    suspend fun providers() = json(request("providers/proxies").build()) { root ->
        val providers = root.getJSONObject("providers")
        val nodes = mutableMapOf<String, Node>()
        val seen = mutableSetOf<String>()
        val subscriptions = mutableListOf<ProxyProvider>()
        for (key in providers.keys().asSequence().sorted()) {
            val provider = providers.optJSONObject(key) ?: continue
            val vehicle = provider.optString("vehicleType")
            val label = (provider.opt("name") as? String) ?: key
            if (vehicle == "Compatible" || label == "default") continue
            val source = key.takeIf { safeProviderName(it) && validProxyName(it) }
            subscriptions += proxyProvider(label, provider, subscriptions.size + 1, source)
            val proxies = provider.optJSONArray("proxies") ?: continue
            for (i in 0 until proxies.length()) {
                val proxy = proxies.optJSONObject(i) ?: continue
                val name = proxy.optString("name")
                // Group membership contains names only. Never pick a provider by iteration order.
                if (name.isEmpty()) continue
                if (!seen.add(name)) nodes.remove(name)
                else if (source != null) nodes[name] = node(proxy).copy(provider = source)
            }
        }
        Providers(nodes, subscriptions)
    }

    // The controller accepts Authorization during the upgrade. Never put a key in the URL.
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    fun connections(): Flow<ConnectionFrame> = callbackFlow<ConnectionFrame> {
        var sequence = 0L
        val socket = http.newWebSocket(request("connections").build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > 8 * 1024 * 1024) {
                    close(IOException("Connection frame too large"))
                    return
                }
                try {
                    trySend(connectionFrame(JSONObject(text), sequence++))
                } catch (e: JSONException) {
                    close(e)
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                close()
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                close(response?.let { ApiError(it.code) } ?: IOException("Connection stream interrupted"))
            }
        })
        awaitClose { socket.cancel() }
    }.buffer(2, BufferOverflow.DROP_OLDEST).timeout(8.seconds)

    // The selection is a snapshot. A blanket DELETE could also terminate newer connections.
    suspend fun closeConnection(id: String) {
        require(id.isNotBlank() && id != "." && id != ".." && id.length <= 256)
        val delete = request("connections") { addPathSegment(id) }.delete().build()
        exchange<Unit>(singleAttempt, delete, 204) { _, send -> send(Unit) }.single()
    }

    suspend fun select(group: String, node: String) {
        val body = JSONObject().put("name", node).toString().toRequestBody(jsonType)
        require(validProxyName(group))
        val put = request("proxies") { addPathSegment(group) }.put(body).build()
        exchange<Unit>(singleAttempt, put, 204) { _, send -> send(Unit) }.single()
    }

    suspend fun upgrade(target: Update) {
        require(target in backend.updates)
        val path = if (target == Update.CORE) "upgrade" else "upgrade/ui"
        postAction(path, updates)
    }

    suspend fun restart() {
        require(backend.mihomo)
        postAction("restart", singleAttempt)
    }

    private suspend fun postAction(path: String, client: OkHttpClient) {
        val post = request(path).post(ByteArray(0).toRequestBody()).build()
        json(post, client) {
            if (it.opt("status") != "ok") throw JSONException("Unexpected action status")
        }
    }

    private fun <T> lines(path: String, decode: (JSONObject) -> T): Flow<T> =
        exchange<T>(if (path == "logs") stream else rates, request(path).build(), 200) { source, send ->
            while (!source.exhausted()) send(decode(JSONObject(source.readUtf8LineStrict(65536))))
        }.buffer(100, BufferOverflow.DROP_OLDEST)

    fun logs() = lines("logs") {
        LogEntry(it.getString("type").take(24), it.getString("payload").take(2048), System.currentTimeMillis())
    }

    // The controller deliberately sends an initial zero for chart initialization.
    fun memory() = lines("memory") { it.getLong("inuse") }.filter { it > 0 }

    fun traffic() = lines("traffic") {
        Traffic(it.getLong("up"), it.getLong("down"),
            it.optLong("upTotal", -1).takeIf { bytes -> bytes >= 0 },
            it.optLong("downTotal", -1).takeIf { bytes -> bytes >= 0 })
    }

    private companion object {
        val groupTypes = setOf("Selector", "URLTest", "Fallback", "LoadBalance")
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val http = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
        // OkHttp 4.12 retries 503 + Retry-After: 0 even with retryOnConnectionFailure(false).
        val singleAttempt = http.newBuilder().addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (response.code == 503) response.newBuilder().removeHeader("Retry-After").build() else response
        }.build()
        val updates = singleAttempt.newBuilder().readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(125, TimeUnit.SECONDS).build()
        // A quiet controller need not emit any events for a long time.
        val stream = http.newBuilder().readTimeout(0, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS).build()
        // Unlike logs, traffic and memory both emit every second.
        val rates = stream.newBuilder().readTimeout(8, TimeUnit.SECONDS).build()
    }
}
