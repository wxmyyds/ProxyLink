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
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import org.json.JSONException
import org.json.JSONObject

internal data class Group(val name: String, val current: String, val choices: List<String>)
internal enum class Update { PANEL, CORE }
internal class ApiError(val code: Int) : IOException()

internal class Controller(private val secret: String, port: Int = 9090) {
    private val base = "http://127.0.0.1:$port/".toHttpUrl()

    private fun request(path: String, group: String? = null): Request.Builder {
        val url = base.newBuilder().addPathSegments(path)
        if (group != null) {
            require(group.isNotEmpty() && group != "." && group != "..")
            url.addPathSegment(group)
        }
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

    suspend fun version() = json(request("version").build()) { it.getString("version") }

    suspend fun groups() = json(request("proxies").build()) { root ->
        val proxies = root.getJSONObject("proxies")
        proxies.keys().asSequence().mapNotNull { name ->
            val proxy = proxies.getJSONObject(name)
            if (proxy.getString("type") != "Selector" || proxy.optBoolean("hidden")) {
                return@mapNotNull null
            }
            val choices = proxy.getJSONArray("all")
            Group(name, proxy.getString("now"), List(choices.length()) { choices.getString(it) })
        }.sortedBy { it.name }.toList()
    }

    suspend fun select(group: String, node: String) {
        val body = JSONObject().put("name", node).toString().toRequestBody(jsonType)
        val put = request("proxies", group).put(body).build()
        exchange<Unit>(http, put, 204) { _, send -> send(Unit) }.single()
    }

    suspend fun upgrade(target: Update) {
        val path = if (target == Update.CORE) "upgrade" else "upgrade/ui"
        val post = request(path).post(ByteArray(0).toRequestBody()).build()
        json(post, updates) {
            if (it.getString("status") != "ok") throw JSONException("Unexpected upgrade status")
        }
    }

    fun logs(): Flow<String> {
        val url = base.newBuilder().addPathSegment("logs").addQueryParameter("level", "info").build()
        val get = request("logs").url(url).build()
        return exchange<String>(stream, get, 200) { source, send ->
            while (!source.exhausted()) {
                val line = JSONObject(source.readUtf8LineStrict(65536))
                send("${line.getString("type")}  ${line.getString("payload")}".take(2048))
            }
        }.buffer(100, BufferOverflow.DROP_OLDEST)
    }

    private companion object {
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val http = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
        val updates = http.newBuilder().readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(125, TimeUnit.SECONDS).build()
        // A quiet controller need not emit any events for a long time.
        val stream = http.newBuilder().readTimeout(0, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS).build()
    }
}
