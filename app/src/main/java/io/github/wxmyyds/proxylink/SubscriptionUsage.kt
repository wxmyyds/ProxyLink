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

// Only keep the display label and the four counters. Some configurations use a URL as the key.
internal fun subscriptionUsage(key: String, info: JSONObject?, index: Int): SubscriptionUsage {
    val name = key.takeUnless { it.isBlank() || "://" in it || '?' in it || '\n' in it }
        ?.take(80) ?: "订阅 $index"
    fun field(key: String) = info?.optLong(key, -1)?.takeIf { it >= 0 }
    return SubscriptionUsage(name, field("Upload"), field("Download"),
        field("Total")?.takeIf { it > 0 }, field("Expire")?.takeIf { it in 1..253402300799L })
}
