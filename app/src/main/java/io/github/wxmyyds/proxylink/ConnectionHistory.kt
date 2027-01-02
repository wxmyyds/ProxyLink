package io.github.wxmyyds.proxylink

import okhttp3.HttpUrl
import org.json.JSONException
import org.json.JSONObject

// Port of zashboard's clash accessor, connections and conn-history. See assets/licenses/zashboard.txt.
internal data class Connection(
    val source: String, val destination: String, val process: String,
    val outbound: String, val group: String, val bytes: Totals,
    // Session-only fields. Dimension.key continues to use the registrable destination above.
    val chains: List<String> = listOf(outbound, group).filter(String::isNotEmpty).distinct(),
    val start: String = "", val rule: String = "", val rulePayload: String = "",
    val host: String = destination, val sniffHost: String = "", val destinationIP: String = "",
    val destinationPort: String = "", val sourcePort: String = "", val remoteDestination: String = "",
    val network: String = "", val type: String = "", val geo: List<String> = emptyList(),
    val inboundUser: String = "", val inboundName: String = "", val inboundPort: String = "",
)
// Callers look up the same ID in adjacent snapshots before checking its lifetime.
internal fun Connection.continues(other: Connection?) = other?.start == start

internal data class ConnectionFrame(
    val active: Map<String, Connection>, val upload: Long?, val download: Long?, val sequence: Long = 0,
)

internal enum class Dimension(val label: String) {
    SOURCE("来源 IP"), DESTINATION("目标"), PROCESS("进程"), OUTBOUND("出站节点"), GROUP("策略组");

    fun key(item: Connection) = when (this) {
        SOURCE -> item.source
        DESTINATION -> item.destination
        PROCESS -> item.process
        OUTBOUND -> item.outbound
        GROUP -> item.group
    }.ifEmpty { "-" }
}

internal enum class Cleanup(val label: String, val days: Int) {
    NEVER("从不", 0), WEEK("每周", 7), MONTH("每月", 30), QUARTER("每季度", 90),
}

internal enum class HistorySort(val label: String) {
    NAME("名称"), DOWNLOAD("下载"), UPLOAD("上传"), TOTAL("总流量"), COUNT("连接数"),
}

internal data class Totals(val count: Long, val up: Long?, val down: Long?) {
    val total get() = sum(up, down)
    operator fun plus(other: Totals) = Totals(count + other.count, sum(up, other.up), sum(down, other.down))
    private fun sum(a: Long?, b: Long?) = if (a != null && b != null && a <= Long.MAX_VALUE - b) a + b else null
}

private fun Totals?.adding(bytes: Totals) = this?.plus(bytes) ?: bytes

internal data class HistoryView(
    val dimension: Dimension = Dimension.SOURCE,
    val cleanup: Cleanup = Cleanup.MONTH,
    val since: Long = 0,
    val rows: Map<String, Totals> = emptyMap(),
    val sort: HistorySort = HistorySort.DOWNLOAD,
    val descending: Boolean = true,
    private val aggregate: Totals? = null,
) {
    // Standalone views may supply just rows; a live book includes the untrimmed aggregate.
    val summary get() = aggregate ?: rows.values.reduceOrNull(Totals::plus)

    fun rankedRows(): List<Map.Entry<String, Totals>> {
        val comparator: Comparator<Map.Entry<String, Totals>> = when (sort) {
            HistorySort.NAME -> compareBy { it.key }
            HistorySort.DOWNLOAD -> compareBy { it.value.down }
            HistorySort.UPLOAD -> compareBy { it.value.up }
            HistorySort.TOTAL -> compareBy { it.value.total }
            HistorySort.COUNT -> compareBy { it.value.count }
        }
        val order = if (descending) comparator.reversed() else comparator
        return rows.entries.sortedWith(order.thenBy { it.key })
    }
}

internal data class HistoryArchive(
    val since: Long = System.currentTimeMillis(),
    val dimension: Dimension = Dimension.SOURCE,
    val cleanup: Cleanup = Cleanup.MONTH,
    val closed: Map<Dimension, Map<String, Totals>> = emptyMap(),
    val sort: HistorySort = HistorySort.DOWNLOAD,
    val descending: Boolean = true,
    val closedTotals: Totals? = null,
)

private fun Any?.safeText() = (this as? String)?.takeIf(::safeProviderName)
    ?.takeUnless { it.contains("Bearer ", ignoreCase = true) }.orEmpty()

private fun JSONObject.field(key: String) = opt(key).safeText().take(256)

private fun JSONObject.port(key: String): String {
    val port = when (val value = opt(key)) {
        is Int -> value
        is String -> value.toIntOrNull()
        else -> null
    }
    return port?.takeIf { it in 1..65535 }?.toString().orEmpty()
}

private fun JSONObject.strings(key: String): List<String> {
    val values = optJSONArray(key) ?: return emptyList()
    return List(values.length()) { values.opt(it).safeText().take(256) }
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

internal fun connectionFrame(root: JSONObject, sequence: Long = 0): ConnectionFrame {
    val list = if (root.has("connections") && root.isNull("connections")) null else root.getJSONArray("connections")
    val active = mutableMapOf<String, Connection>()
    val domains = mutableMapOf<String, String>()
    fun JSONObject.counter(name: String) = optLong(name, -1).takeIf { it >= 0 }
    for (i in 0 until (list?.length() ?: 0)) {
        val item = list!!.getJSONObject(i)
        val id = item.opt("id").safeText().takeIf { it.length in 1..256 && it != "." && it != ".." }
            ?: throw JSONException("Invalid connection ID")
        if (id in active) throw JSONException("Duplicate connection ID")
        val meta = item.optJSONObject("metadata") ?: JSONObject()
        val host = meta.field("host")
        val sniff = meta.field("sniffHost")
        val ip = meta.field("destinationIP")
        val target = host.ifEmpty { sniff }.ifEmpty { ip }
        val process = meta.opt("process").safeText().ifEmpty { meta.opt("processPath").safeText() }
            .substringAfterLast('/').substringAfterLast('\\').take(256)
        val chains = item.strings("chains")
        active[id] = Connection(
            source = meta.field("sourceIP"), destination = domains.getOrPut(target) { domain(target) }, process = process,
            outbound = chains.firstOrNull().orEmpty(), group = chains.lastOrNull().orEmpty(),
            bytes = Totals(1, item.counter("upload"), item.counter("download")),
            chains = chains.filter(String::isNotEmpty), start = item.field("start"),
            rule = item.field("rule"), rulePayload = item.field("rulePayload"),
            host = host, sniffHost = sniff, destinationIP = ip, destinationPort = meta.port("destinationPort"),
            sourcePort = meta.port("sourcePort"), remoteDestination = meta.field("remoteDestination"),
            network = meta.field("network"), type = meta.field("type"),
            geo = meta.strings("destinationGeoIP").filter(String::isNotEmpty),
            inboundUser = meta.field("inboundUser"), inboundName = meta.field("inboundName"),
            inboundPort = meta.port("inboundPort"),
        )
    }
    return ConnectionFrame(active, root.counter("uploadTotal"), root.counter("downloadTotal"), sequence)
}

// One book per local controller. Only the latest active IDs are kept; only closed aggregates persist.
internal class ConnectionHistory(archive: HistoryArchive = HistoryArchive()) {
    private var since = archive.since
    private var dimension = archive.dimension
    private var cleanup = archive.cleanup
    private var sort = archive.sort
    private var descending = archive.descending
    private val closed = Dimension.entries.associateWith { archive.closed[it].orEmpty().toMutableMap() }
    // Legacy dimensions overlap and may be trimmed independently. Recover from the
    // one retaining the most connections, never a sum across dimensions.
    private var closedTotals = archive.closedTotals ?: closed.values
        .mapNotNull { it.values.reduceOrNull(Totals::plus) }.maxByOrNull { it.count }
    private var active: Map<String, Connection> = emptyMap()
    var dirty = false
        private set

    // A gap invalidates the live baseline, not the already closed history.
    fun interrupt() { active = emptyMap() }

    fun update(frame: ConnectionFrame, now: Long = System.currentTimeMillis()) {
        expire(now)
        for ((id, item) in active) {
            if (item.continues(frame.active[id])) continue
            closedTotals = closedTotals.adding(item.bytes)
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
        this[key] = this[key].adding(bytes)
    }

    fun view(): HistoryView {
        val rows = closed.getValue(dimension).toMutableMap()
        var summary = closedTotals
        for (item in active.values) {
            rows.add(dimension.key(item), item.bytes)
            summary = summary.adding(item.bytes)
        }
        return HistoryView(dimension, cleanup, since, rows, sort, descending, summary)
    }

    fun configure(group: Dimension, interval: Cleanup, now: Long = System.currentTimeMillis()) {
        dimension = group
        cleanup = interval
        dirty = true
        expire(now)
    }

    // Ranking is a display preference, not a reason to expire closed records.
    fun sortBy(field: HistorySort, descending: Boolean) {
        if (sort == field && this.descending == descending) return
        sort = field
        this.descending = descending
        dirty = true
    }

    private fun expire(now: Long) {
        if (cleanup.days != 0 && now - since >= cleanup.days * 86_400_000L) clear(now)
    }

    fun clear(now: Long = System.currentTimeMillis()) {
        closedTotals = null
        closed.values.forEach { it.clear() }
        since = now
        dirty = true
    }

    fun archive() = HistoryArchive(since, dimension, cleanup, closed.mapValues { it.value.toMap() },
        sort, descending, closedTotals)
    fun markSaved() { dirty = false }
    fun markFailed() { dirty = true }
}
