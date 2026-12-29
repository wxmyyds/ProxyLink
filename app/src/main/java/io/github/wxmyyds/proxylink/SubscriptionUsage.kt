package io.github.wxmyyds.proxylink

import org.json.JSONObject

internal data class Providers(val nodes: Map<String, Node>, val usage: List<SubscriptionUsage>)

internal data class SubscriptionUsage(
    val name: String,
    val upload: Long?,
    val download: Long?,
    val total: Long?,
    val expiresAt: Long?,
) {
    val used: Long? = if (upload != null && download != null && upload <= Long.MAX_VALUE - download)
        upload + download else null
    val remaining: Long? = if (used != null && total != null) (total - used).coerceAtLeast(0) else null
}

internal data class QuotaSummary(val used: Long, val total: Long)

// A partial sum would understate usage or invent a limit for an unmetered subscription.
internal fun List<SubscriptionUsage>.quotaSummary(): QuotaSummary? {
    if (size < 2) return null
    var used = 0L
    var total = 0L
    for (subscription in this) {
        val amount = subscription.used ?: return null
        val limit = subscription.total ?: return null
        if (amount > Long.MAX_VALUE - used || limit > Long.MAX_VALUE - total) return null
        used += amount
        total += limit
    }
    return QuotaSummary(used, total)
}

// Only keep the display label and the four counters. Some configurations use a URL as the key.
internal fun subscriptionUsage(key: String, info: JSONObject?, index: Int): SubscriptionUsage {
    val name = key.takeUnless { it.isBlank() || "://" in it || '?' in it || '\n' in it }
        ?.take(80) ?: "订阅 $index"
    fun field(key: String) = info?.optLong(key, -1)?.takeIf { it >= 0 }
    return SubscriptionUsage(name, field("Upload"), field("Download"),
        field("Total")?.takeIf { it > 0 }, field("Expire")?.takeIf { it in 1..253402300799L })
}
