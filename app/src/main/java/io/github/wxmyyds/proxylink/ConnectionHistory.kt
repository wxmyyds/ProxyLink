package io.github.wxmyyds.proxylink

import okhttp3.HttpUrl
import org.json.JSONObject

// Port of zashboard's clash accessor, connections and conn-history. See assets/licenses/zashboard.txt.
internal data class Route(val source: String, val rule: String, val entry: String, val exit: String)
internal data class Connection(val route: Route, val destination: String, val process: String, val bytes: Totals)
internal data class ConnectionFrame(
    val active: Map<String, Connection>, val upload: Long?, val download: Long?,
)

internal enum class Dimension(val label: String) {
    SOURCE("来源 IP"), DESTINATION("目标"), PROCESS("进程"), OUTBOUND("出站节点"), GROUP("策略组");

    fun key(item: Connection) = when (this) {
        SOURCE -> item.route.source
        DESTINATION -> item.destination
        PROCESS -> item.process
        OUTBOUND -> item.route.exit
        GROUP -> item.route.entry
    }.ifEmpty { "-" }
}

internal enum class Cleanup(val label: String, val days: Int) {
    NEVER("从不", 0), WEEK("每周", 7), MONTH("每月", 30), QUARTER("每季度", 90),
}

internal data class Totals(val count: Long, val up: Long?, val down: Long?) {
    val total get() = sum(up, down)
    operator fun plus(other: Totals) = Totals(count + other.count, sum(up, other.up), sum(down, other.down))
    private fun sum(a: Long?, b: Long?) = if (a != null && b != null && a <= Long.MAX_VALUE - b) a + b else null
}

internal data class HistoryView(
    val dimension: Dimension = Dimension.SOURCE,
    val cleanup: Cleanup = Cleanup.MONTH,
    val since: Long = 0,
    val rows: Map<String, Totals> = emptyMap(),
)

internal data class HistoryArchive(
    val since: Long = System.currentTimeMillis(),
    val dimension: Dimension = Dimension.SOURCE,
    val cleanup: Cleanup = Cleanup.MONTH,
    val closed: Map<Dimension, Map<String, Totals>> = emptyMap(),
)

private fun JSONObject.field(key: String): String {
    val text = opt(key) as? String ?: return ""
    return if ("://" in text || '?' in text) "-" else text.take(256)
}

// Use OkHttp's bundled public suffix list (including private registries); this never does DNS.
private fun domain(host: String): String {
    if (host.isEmpty() || ':' in host || host.all { it.isDigit() || it == '.' }) return host
    return try {
        HttpUrl.Builder().scheme("https").host(host).build().topPrivateDomain() ?: host
    } catch (_: IllegalArgumentException) {
        host
    }
}

internal fun connectionFrame(root: JSONObject): ConnectionFrame {
    val list = if (root.has("connections") && root.isNull("connections")) null else root.getJSONArray("connections")
    val active = mutableMapOf<String, Connection>()
    val domains = mutableMapOf<String, String>()
    fun JSONObject.counter(name: String) = optLong(name, -1).takeIf { it >= 0 }
    for (i in 0 until (list?.length() ?: 0)) {
        val item = list!!.getJSONObject(i)
        val id = item.getString("id")
        val meta = item.optJSONObject("metadata") ?: JSONObject()
        val host = meta.field("host").ifEmpty { meta.field("sniffHost") }.ifEmpty { meta.field("destinationIP") }
        val process = meta.field("process").ifEmpty {
            meta.field("processPath").substringAfterLast('/').substringAfterLast('\\')
        }
        val payload = item.field("rulePayload")
        val rule = item.field("rule") + if (payload.isEmpty()) "" else ": $payload"
        val chains = item.optJSONArray("chains")
        fun hop(index: Int) = (chains?.opt(index) as? String)?.takeUnless { "://" in it || '?' in it }?.take(256).orEmpty()
        val route = Route(meta.field("sourceIP"), rule, hop((chains?.length() ?: 0) - 1), hop(0))
        active[id] = Connection(route, domains.getOrPut(host) { domain(host) }, process,
            Totals(1, item.counter("upload"), item.counter("download")))
    }
    return ConnectionFrame(active, root.counter("uploadTotal"), root.counter("downloadTotal"))
}

// One book per local controller. Only the latest active IDs are kept; only closed aggregates persist.
internal class ConnectionHistory(archive: HistoryArchive = HistoryArchive()) {
    private var since = archive.since
    private var dimension = archive.dimension
    private var cleanup = archive.cleanup
    private val closed = Dimension.entries.associateWith { archive.closed[it].orEmpty().toMutableMap() }
    private var active: Map<String, Connection> = emptyMap()
    var dirty = false
        private set

    fun update(frame: ConnectionFrame, now: Long = System.currentTimeMillis()) {
        expire(now)
        for ((id, item) in active) {
            if (id in frame.active) continue
            for ((key, map) in closed) map.add(key.key(item), item.bytes)
            dirty = true
        }
        active = frame.active
        for (map in closed.values) {
            if (map.size <= 2000) continue
            val keep = map.entries.sortedByDescending { it.value.down }.take(1500).associate { it.toPair() }
            map.clear()
            map.putAll(keep)
        }
    }

    private fun MutableMap<String, Totals>.add(key: String, bytes: Totals) {
        this[key] = this[key]?.plus(bytes) ?: bytes
    }

    fun view(): HistoryView {
        val rows = closed.getValue(dimension).toMutableMap()
        for (item in active.values) rows.add(dimension.key(item), item.bytes)
        return HistoryView(dimension, cleanup, since, rows)
    }

    fun configure(group: Dimension, interval: Cleanup, now: Long = System.currentTimeMillis()) {
        dimension = group
        cleanup = interval
        dirty = true
        expire(now)
    }

    private fun expire(now: Long) {
        if (cleanup.days != 0 && now - since >= cleanup.days * 86_400_000L) clear(now)
    }

    fun clear(now: Long = System.currentTimeMillis()) {
        closed.values.forEach { it.clear() }
        since = now
        dirty = true
    }

    fun archive() = HistoryArchive(since, dimension, cleanup, closed.mapValues { it.value.toMap() })
    fun markSaved() { dirty = false }
    fun markFailed() { dirty = true }
}
