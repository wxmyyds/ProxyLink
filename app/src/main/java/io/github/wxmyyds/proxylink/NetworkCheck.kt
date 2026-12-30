package io.github.wxmyyds.proxylink

import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import org.json.JSONException
import org.json.JSONObject

internal const val NETWORK_ROUNDS = 10

internal enum class LatencyTarget(val title: String, val host: String) {
    BAIDU("Baidu", "apps.bdimg.com"), CLOUDFLARE("Cloudflare", "www.cloudflare.com"),
    GITHUB("GitHub", "github.githubassets.com"), YOUTUBE("YouTube", "yt3.ggpht.com"),
}

internal enum class ExitApi(val title: String, val host: String, val path: String = "/") {
    IPIP("IPIP.net", "myip.ipip.net", "/json"), IPSB("IP.SB", "api.ip.sb", "/geoip"),
    IPWHOIS("IPWhois", "ipwho.is"), IPAPI("ipapi.is", "api.ipapi.is"),
}

internal data class LatencyStats(val min: Int, val avg: Int, val max: Int)

internal fun latencyStats(samples: List<Int>): LatencyStats? {
    val ok = samples.filter { it > 0 }
    if (ok.isEmpty()) return null
    return LatencyStats(ok.min(), ok.average().roundToInt(), ok.max())
}

internal sealed interface ExitResult {
    data object Loading : ExitResult
    data object Failed : ExitResult
    class Success(private val masked: String, private val full: String) : ExitResult {
        fun display(reveal: Boolean) = if (reveal) full else masked
    }
}

internal data class ExitSlot(val api: ExitApi, val result: ExitResult? = null)

internal sealed interface NetworkRequest {
    sealed interface Probe : NetworkRequest
    data object Measure : Probe
    data object Lookup : Probe
    data class Select(val slot: Int, val api: ExitApi) : Probe
    data class Confirm(val consent: NetworkConsent) : NetworkRequest
    data object Dismiss : NetworkRequest
    data object ToggleVisibility : NetworkRequest
    data object Revoke : NetworkRequest
}

// Identity ties approval to one displayed prompt, even across stop() and a new session.
internal class NetworkConsent(val probe: NetworkRequest.Probe)

internal data class NetworkState(
    val authorized: Boolean = false,
    val pending: NetworkConsent? = null,
    val samples: Map<LatencyTarget, List<Int>> = emptyMap(),
    val exits: List<ExitSlot> = listOf(ExitSlot(ExitApi.IPIP), ExitSlot(ExitApi.IPSB)),
    val reveal: Boolean = false,
) {
    val measuring get() = samples.values.any { it.size < NETWORK_ROUNDS }

    fun withExit(index: Int, slot: ExitSlot) = copy(exits = exits.toMutableList().apply { set(index, slot) })
}

internal class NetworkChecks(
    private val fetch: suspend (Request, Int) -> ByteString? = ::fetchPublic,
) {
    private val mutable = MutableStateFlow(NetworkState())
    val state: StateFlow<NetworkState> = mutable.asStateFlow()
    private var measurements: Job? = null
    private val lookups = arrayOfNulls<Job>(state.value.exits.size)

    @Synchronized
    fun start(scope: CoroutineScope, request: NetworkRequest) {
        if (!scope.isActive) return
        val current = state.value
        val probe: NetworkRequest.Probe = when (request) {
            NetworkRequest.Revoke -> return stop()
            NetworkRequest.Dismiss -> {
                mutable.value = current.copy(pending = null)
                return
            }
            NetworkRequest.ToggleVisibility -> {
                if (current.exits.any { it.result is ExitResult.Success }) {
                    mutable.value = current.copy(reveal = !current.reveal)
                }
                return
            }
            is NetworkRequest.Confirm -> {
                if (current.pending !== request.consent) return
                mutable.value = current.copy(authorized = true, pending = null)
                request.consent.probe
            }
            is NetworkRequest.Probe -> {
                if (request is NetworkRequest.Select && (request.slot !in current.exits.indices ||
                        current.exits[request.slot].api == request.api)) return
                if (!current.authorized) {
                    mutable.value = current.copy(pending = NetworkConsent(request))
                    return
                }
                request
            }
        }
        when (probe) {
            NetworkRequest.Measure -> measure(scope)
            NetworkRequest.Lookup -> current.exits.forEachIndexed { index, slot -> lookup(scope, index, slot.api) }
            is NetworkRequest.Select -> lookup(scope, probe.slot, probe.api)
        }
    }

    @Synchronized
    fun stop() {
        measurements?.cancel()
        measurements = null
        lookups.forEach { it?.cancel() }
        lookups.fill(null)
        mutable.value = NetworkState()
    }

    // A cancelled worker must not publish between a replacement/stop and its next suspension.
    private suspend fun publish(change: (NetworkState) -> NetworkState) {
        val context = currentCoroutineContext()
        synchronized(this) {
            context.ensureActive()
            mutable.value = change(state.value)
        }
    }

    private fun measure(scope: CoroutineScope) {
        if (state.value.measuring) return
        mutable.value = state.value.copy(samples = LatencyTarget.entries.associateWith { emptyList() })
        measurements = scope.launch(Dispatchers.Default) {
            for (target in LatencyTarget.entries) launch {
                repeat(NETWORK_ROUNDS) {
                    ensureActive()
                    val request = publicGet("https://${target.host}/favicon.ico?_=${System.currentTimeMillis()}")
                    val started = System.nanoTime()
                    val body = fetch(request, 256 * 1024)
                    val elapsed = (System.nanoTime() - started) / 1_000_000.0
                    // Like img.onerror, a portal's HTML with HTTP 200 isn't a successful favicon load.
                    val sample = if (body != null && iconHeaders.any { body.startsWith(it) }) {
                        elapsed.roundToInt().coerceAtLeast(1)
                    } else 0
                    publish { state ->
                        val values = state.samples.getValue(target) + sample
                        state.copy(samples = state.samples + (target to values))
                    }
                }
            }
        }
    }

    private fun lookup(scope: CoroutineScope, index: Int, api: ExitApi) {
        lookups[index]?.cancel()
        mutable.value = state.value.withExit(index, ExitSlot(api, ExitResult.Loading)).copy(reveal = false)
        lookups[index] = scope.launch(Dispatchers.Default) {
            val body = fetch(publicGet("https://${api.host}${api.path}"), 32 * 1024)
            val result = body?.let { parseExit(api, it.utf8()) } ?: ExitResult.Failed
            publish { it.withExit(index, ExitSlot(api, result)) }
        }
    }
}

private val iconHeaders = listOf("00000100", "89504e470d0a1a0a", "47494638", "ffd8ff").map { it.decodeHex() }

// No controller client, credentials, arbitrary URLs, system proxy or redirect targets.
private val publicClient by lazy {
    OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS).build()
}

private fun publicGet(url: String) = Request.Builder().url(url).header("Cache-Control", "no-store").build()

private suspend fun fetchPublic(request: Request, limit: Int): ByteString? = suspendCancellableCoroutine { pending ->
    val call = publicClient.newCall(request)
    pending.invokeOnCancellation { call.cancel() }
    if (!pending.isActive) return@suspendCancellableCoroutine
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = pending.resume(null)

        override fun onResponse(call: Call, response: Response) {
            val bytes = try {
                response.use { it.networkBody(limit) }
            } catch (_: IOException) {
                null
            }
            pending.resume(bytes)
        }
    })
}

internal fun Response.networkBody(limit: Int): ByteString? {
    val payload = body ?: return null
    if (!isSuccessful || payload.contentLength() > limit) return null
    val source = payload.source()
    // Bound unknown-length and transparently decompressed responses too.
    if (source.request(limit + 1L)) return null
    return source.readByteString().takeIf { it.size > 0 }
}

private fun maskAddress(ip: String): String? {
    if (ip.length !in 2..45) return null
    if (':' !in ip) {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        for (part in parts) {
            val octet = part.toIntOrNull() ?: return null
            if (octet !in 0..255 || octet.toString() != part) return null
        }
        return "***.***.***.***"
    }
    // Parse only a numeric IPv6 literal; never perform a DNS lookup on data returned by a service.
    if (ip.any { it !in "0123456789abcdefABCDEF:." }) return null
    val normalized = "https://[$ip]/".toHttpUrlOrNull()?.host ?: return null
    if (':' !in normalized) return "***.***.***.***"
    val prefix = normalized.substringBefore("::").split(':')
    val first = prefix.first().ifEmpty { "0" }
    return "$first:${prefix.getOrNull(1) ?: "0"}:****:****"
}

private fun Any?.field(): String = (this as? String).orEmpty().trim().take(96)
    .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }

internal fun parseExit(api: ExitApi, json: String): ExitResult.Success? {
    val root = try { JSONObject(json) } catch (_: JSONException) { return null }
    val data = if (api == ExitApi.IPIP) {
        if (root.opt("ret") != "ok") return null
        root.optJSONObject("data") ?: return null
    } else root
    val ip = (data.opt("ip") as? String)?.trim() ?: return null
    val masked = maskAddress(ip) ?: return null
    val labels = when (api) {
        ExitApi.IPIP -> {
            val location = data.optJSONArray("location")
            List(location?.length() ?: 0) { location?.opt(it).field() }
        }
        ExitApi.IPSB -> listOf(data.opt("country").field(),
            data.opt("organization").field().ifEmpty { data.opt("asn_organization").field() })
        ExitApi.IPWHOIS -> {
            if (data.opt("success") != true) return null
            listOf(data.opt("country").field(), data.optJSONObject("connection")?.opt("org").field())
        }
        ExitApi.IPAPI -> {
            if (data.has("error")) return null
            listOf(data.opt("cc").field(), data.opt("asn_org").field().ifEmpty { data.opt("company_name").field() })
        }
    }
    val clean = labels.map { if (it.contains(ip, ignoreCase = true)) "" else it }
    val label = clean.filter { it.isNotBlank() }.distinct().joinToString(" ").take(160)
    val privateLabel = if (api == ExitApi.IPIP) "${clean.firstOrNull().orEmpty().ifBlank { "**" }} ** ** **" else label
    fun format(text: String, address: String) = if (text.isBlank()) address else "$text ($address)"
    return ExitResult.Success(format(privateLabel, masked), format(label, ip))
}
