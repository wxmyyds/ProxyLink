package io.github.wxmyyds.proxylink

import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import org.json.JSONArray
import org.json.JSONObject

// Port of zashboard's connection list. See assets/licenses/zashboard.txt.
internal enum class ConnectionField(val label: String) {
    HOST("主机"), TYPE("类型"), PROCESS("进程"), SNIFF("嗅探域名"), RULE("规则"), START("开始时间"),
    INBOUND("入站"), SOURCE("来源 IP"), SOURCE_PORT("来源端口"), DESTINATION("目标 IP"),
    ADDRESS_TYPE("目标类型"), REMOTE("远端地址"), GEO("GeoIP"), CHAIN("代理链"), OUTBOUND("出站节点"),
    DOWN_RATE("下载速率"), UP_RATE("上传速率"), DOWNLOAD("下载量"), UPLOAD("上传量"),
}

internal data class ConnectionSnapshot(
    val active: List<ConnectionRow> = emptyList(),
    val closed: List<ConnectionRow> = emptyList(),
    val time: Long = 0,
) {
    // Missing or malformed timestamps can still contribute counters, not DELETE authority.
    val liveTargets by lazy { active.mapNotNullTo(hashSetOf()) { row -> row.target.takeIf { row.started != null } } }
}

// Reuse the same token only for uninterrupted observations of this connection.
// Even if a backend recycles an ID, an old confirmation cannot follow it.
internal class ConnectionTarget(val id: String) {
    val rowKey = next.incrementAndGet()
    private companion object { val next = java.util.concurrent.atomic.AtomicLong() }
}

private const val CLOSED_LIMIT = 500

internal class ConnectionTracker {
    private var previous = emptyMap<String, ConnectionRow>()
    private var previousElapsedMillis = 0L
    private var closed = emptyList<ConnectionRow>()

    // A gap is not an empty snapshot. Neither rates nor end times can be inferred across it.
    fun interrupt() { previous = emptyMap() }

    fun update(
        frame: ConnectionFrame,
        now: Long = System.currentTimeMillis(),
        elapsedMillis: Long = System.nanoTime() / 1_000_000L,
    ): ConnectionSnapshot {
        // Only wall time is comparable with the controller's start timestamps.
        val interval = elapsedMillis - previousElapsedMillis
        fun rate(before: Long?, current: Long?): Long? {
            if (interval <= 0 || before == null || current == null || current < before) return null
            return ((current - before) * 1000.0 / interval).toLong()
        }
        val active = frame.active.mapValues { (id, item) ->
            val last = previous[id]?.takeIf { item.continues(it.item) }
            val started = if (last != null) last.started else startMillis(item.start)
            ConnectionRow(last?.target ?: ConnectionTarget(id), item, started,
                downRate = rate(last?.item?.bytes?.down, item.bytes.down),
                upRate = rate(last?.item?.bytes?.up, item.bytes.up))
        }
        val ended = previous.values.asSequence().filter { active[it.id]?.target !== it.target }.take(CLOSED_LIMIT)
            .map { it.copy(ended = now, downRate = null, upRate = null) }.toList()
        if (ended.isNotEmpty()) closed = ended + closed.take(CLOSED_LIMIT - ended.size)
        previous = active
        previousElapsedMillis = elapsedMillis
        return ConnectionSnapshot(active.values.toList(), closed, now)
    }
}

private fun startMillis(start: String): Long? {
    if (start.isEmpty()) return null
    return try {
        OffsetDateTime.parse(start).takeIf { it.year in 1970..9999 }?.toInstant()?.toEpochMilli()
    } catch (_: DateTimeParseException) { null }
}

internal data class ConnectionRow(
    val target: ConnectionTarget, val item: Connection, val started: Long?, val ended: Long? = null,
    val downRate: Long? = null, val upRate: Long? = null,
) {
    val id get() = target.id
    val chains: List<String> get() = item.chains

    private val address: String get() = with(item) {
        if (outbound.equals("DIRECT", ignoreCase = true)) remoteDestination.ifEmpty { destinationIP }
        else destinationIP
    }

    // Display separators can also be part of a node name. NUL is excluded by safeText.
    fun groupKey(field: ConnectionField, now: Long): String =
        if (field == ConnectionField.CHAIN) chains.joinToString("\u0000") else value(field, now)

    // Display order only. Preserve the controller's order in item.chains and the JSON snapshot.
    fun orderedChain(reverse: Boolean): List<String> = if (reverse) chains.asReversed() else chains

    fun value(field: ConnectionField, now: Long, reverse: Boolean = false, fullChain: Boolean = true): String = with(item) {
        when (field) {
            ConnectionField.HOST -> {
                val name = host.ifEmpty { sniffHost }.ifEmpty { destinationIP }
                when {
                    name.isEmpty() || destinationPort.isEmpty() -> name
                    ':' in name && !name.startsWith('[') -> "[$name]:$destinationPort"
                    else -> "$name:$destinationPort"
                }
            }
            ConnectionField.TYPE -> {
                val quic = network.equals("udp", ignoreCase = true) && (destinationPort == "443" || sniffHost.isNotEmpty())
                listOf(type, if (quic) "QUIC" else network.uppercase()).filter(String::isNotEmpty).joinToString(" | ")
            }
            ConnectionField.PROCESS -> process
            ConnectionField.SNIFF -> sniffHost
            ConnectionField.RULE -> if (rule.isEmpty() || rulePayload.isEmpty()) rule else "$rule:$rulePayload"
            ConnectionField.START -> started?.let { elapsed((ended ?: now) - it) }.orEmpty()
            ConnectionField.INBOUND -> inboundUser.ifEmpty { inboundName }.ifEmpty { inboundPort }
            ConnectionField.SOURCE -> source
            ConnectionField.SOURCE_PORT -> sourcePort
            ConnectionField.DESTINATION -> address.ifEmpty { host }.ifEmpty { sniffHost }
            ConnectionField.ADDRESS_TYPE -> when {
                ':' in address -> "IPv6"
                address.isNotEmpty() && address.all { it.isDigit() || it == '.' } -> "IPv4"
                address.isNotEmpty() || host.isNotEmpty() || sniffHost.isNotEmpty() -> "域名"
                else -> ""
            }
            ConnectionField.REMOTE -> remoteDestination
            ConnectionField.GEO -> geo.joinToString(", ")
            ConnectionField.CHAIN -> {
                val path = orderedChain(reverse)
                val hops = if (fullChain || path.size < 3) path else listOf(path.first(), path.last())
                hops.joinToString(if (reverse) " → " else " ← ")
            }
            ConnectionField.OUTBOUND -> outbound
            ConnectionField.DOWN_RATE -> downRate?.let { "${bytes(it)}/s" }.orEmpty()
            ConnectionField.UP_RATE -> upRate?.let { "${bytes(it)}/s" }.orEmpty()
            ConnectionField.DOWNLOAD -> bytes(item.bytes.down)
            ConnectionField.UPLOAD -> bytes(item.bytes.up)
        }.ifEmpty { "—" }
    }

    // Rebuild only selected fields; never keep the controller JSON or a full process path.
    fun json(): String = with(item) {
        val meta = JSONObject().put("network", network).put("type", type)
            .put("sourceIP", source).put("sourcePort", sourcePort)
            .put("destinationIP", destinationIP).put("destinationPort", destinationPort)
            .put("host", host).put("sniffHost", sniffHost).put("remoteDestination", remoteDestination)
            .put("destinationGeoIP", JSONArray(geo)).put("process", process)
            .put("inboundUser", inboundUser).put("inboundName", inboundName).put("inboundPort", inboundPort)
        JSONObject().put("id", id).put("metadata", meta).put("chains", JSONArray(chains))
            .put("rule", rule).put("rulePayload", rulePayload).put("start", start.takeIf { started != null })
            .put("download", bytes.down).put("upload", bytes.up).toString(2)
    }
}

private fun elapsed(millis: Long): String {
    if (millis < 0) return ""
    val seconds = millis / 1000
    return when {
        seconds < 60 -> "$seconds 秒"
        seconds < 3600 -> "${seconds / 60} 分 ${seconds % 60} 秒"
        else -> "${seconds / 3600} 小时 ${seconds / 60 % 60} 分"
    }
}
