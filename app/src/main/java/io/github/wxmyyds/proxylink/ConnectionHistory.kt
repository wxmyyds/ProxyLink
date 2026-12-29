package io.github.wxmyyds.proxylink

import org.json.JSONObject

// No host, address, rule payload, process, or node names enter the dashboard.
internal data class Route(val protocol: String, val rule: String, val outbound: String)
internal data class Totals(val count: Int, val up: Long?, val down: Long?) {
    operator fun plus(other: Totals) = Totals(count + other.count,
        sum(up, other.up), sum(down, other.down))

    private fun sum(a: Long?, b: Long?) = if (a != null && b != null && a <= Long.MAX_VALUE - b) a + b else null
}

internal data class ConnectionSnapshot(
    val resources: Resources,
    val paths: Map<Route, Int>,
    val history: Map<Route, Totals>,
)

// Owned by one foreground sampling job. Keep only the previous counters for still-active IDs;
// when a connection disappears, its last observed bytes remain in the aggregate, not its ID.
internal class ConnectionHistory {
    private data class Counters(val route: Route, val up: Long?, val down: Long?)
    private var previous = emptyMap<String, Counters>()
    private val totals = mutableMapOf<Route, Totals>()

    fun snapshot(root: JSONObject, nodes: Map<String, Node>): ConnectionSnapshot {
        val connections = if (root.has("connections") && root.isNull("connections")) null
            else root.getJSONArray("connections")
        val current = mutableMapOf<String, Counters>()
        val paths = mutableMapOf<Route, Int>()
        val count = connections?.length() ?: 0
        for (i in 0 until count) {
            val item = connections?.optJSONObject(i) ?: continue
            val route = route(item, nodes)
            paths[route] = (paths[route] ?: 0) + 1
            val id = item.opt("id") as? String ?: continue
            if (id.isBlank() || id in current) continue
            val before = previous[id]
            val now = Counters(before?.route ?: route, item.optLong("upload", -1).takeIf { it >= 0 },
                item.optLong("download", -1).takeIf { it >= 0 })
            current[id] = now
            val change = Totals(if (before == null) 1 else 0,
                delta(now.up, before?.up), delta(now.down, before?.down))
            totals[now.route] = totals[now.route]?.plus(change) ?: change
        }
        previous = current
        return ConnectionSnapshot(Resources(count, root.optLong("memory", -1).takeIf { it >= 0 }),
            paths, totals.toMap())
    }

    private fun delta(now: Long?, old: Long?) = when {
        now == null || old == null || now < old -> now
        else -> now - old
    }

    private fun route(item: JSONObject, nodes: Map<String, Node>): Route {
        val protocol = when (item.optJSONObject("metadata")?.optString("network")) {
            "tcp" -> "TCP"
            "udp" -> "UDP"
            else -> "其他"
        }
        val rule = when (item.optString("rule")) {
            "GeoIP", "SrcGeoIP" -> "GeoIP"
            "GeoSite" -> "GeoSite"
            "RuleSet" -> "规则集"
            "Domain", "DomainSuffix", "DomainKeyword", "DomainRegex", "DomainWildcard" -> "域名"
            "IPCIDR", "IPASN", "IPSuffix", "SrcIPCIDR", "SrcIPASN", "SrcIPSuffix" -> "IP"
            "ProcessPath", "ProcessName", "ProcessPathRegex", "ProcessNameRegex",
            "ProcessPathWildcard", "ProcessNameWildcard" -> "进程"
            "SrcPort", "DstPort", "InPort" -> "端口"
            "Match" -> "兜底"
            "" -> "无规则"
            else -> "其他"
        }
        val exit = item.optJSONArray("chains")?.opt(0) as? String
        val type = exit?.let { nodes[it]?.type }
        val outbound = when {
            exit.isNullOrBlank() -> "未知"
            type == "Direct" || exit == "DIRECT" -> "直连"
            type == "Reject" || type == "RejectDrop" || exit == "REJECT" || exit == "REJECT-DROP" -> "拒绝"
            type == "Compatible" || type == "Pass" || type == "PassRule" || exit == "PASS" -> "其他"
            !type.isNullOrBlank() || !(item.optJSONArray("providerChains")?.opt(0) as? String).isNullOrBlank() -> "代理"
            else -> "未知"
        }
        return Route(protocol, rule, outbound)
    }
}
