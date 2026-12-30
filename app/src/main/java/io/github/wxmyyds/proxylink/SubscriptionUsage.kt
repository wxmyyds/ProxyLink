package io.github.wxmyyds.proxylink

import java.math.BigDecimal
import java.math.RoundingMode
import org.json.JSONObject

internal data class Providers(val nodes: Map<String, Node>, val usage: List<SubscriptionUsage>)

// ProviderTrafficOverview uses a positive quota, not HTTP as a proxy for a subscription.
internal data class SubscriptionUsage(val name: String, val used: Long, val total: Long,
                                      val remaining: Long = (total - used).coerceAtLeast(0)) {
    val percentage: BigDecimal = BigDecimal.valueOf(used).movePointRight(2)
        .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP).stripTrailingZeros()
}

internal fun List<SubscriptionUsage>.quotaSummary(): SubscriptionUsage? {
    if (size < 2) return null
    var used = 0L
    var total = 0L
    var remaining = 0L
    for (item in this) {
        if (item.used > Long.MAX_VALUE - used || item.total > Long.MAX_VALUE - total) return null
        used += item.used
        total += item.total
        // An overrun cannot consume another provider's remaining quota.
        remaining += item.remaining
    }
    return SubscriptionUsage("总流量", used, total, remaining)
}

internal fun subscriptionUsage(key: String, info: JSONObject?, index: Int): SubscriptionUsage? {
    val total = info?.optLong("Total", 0)?.takeIf { it > 0 } ?: return null
    fun field(name: String) = if (!info.has(name)) 0L else info.optLong(name, -1)
    val upload = field("Upload")
    val download = field("Download")
    if (upload < 0 || download < 0 || upload > Long.MAX_VALUE - download) return null
    val name = key.takeUnless { it.isBlank() || "://" in it || '?' in it || '\n' in it }
        ?.take(80) ?: "订阅 $index"
    return SubscriptionUsage(name, upload + download, total)
}
