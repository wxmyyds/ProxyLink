package io.github.wxmyyds.proxylink

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import org.json.JSONObject

internal data class Providers(val nodes: Map<String, Node>, val subscriptions: List<ProxyProvider>)

internal data class ProxyProvider(
    val name: String,
    val vehicle: String? = null,
    val usage: SubscriptionUsage? = null,
    val updatedAt: Long? = null,
    val expire: Long? = null,
    // Original, validated map key, never the shortened display label or a subscription URL.
    val updateKey: String? = null,
)

// Both timestamps are Unix seconds in the UI model. Ignore Go's zero time and out-of-range dates.
private const val LAST_SECOND = 253402300799L

internal fun safeProviderName(name: String) = name.isNotBlank() && "://" !in name && '?' !in name &&
    name.none(Char::isISOControl)

internal fun proxyProvider(label: String, provider: JSONObject, index: Int, source: String?): ProxyProvider {
    val name = label.takeIf(::safeProviderName)?.take(80) ?: "订阅 $index"
    val vehicle = when (val type = provider.optString("vehicleType")) {
        "HTTP", "File", "Inline" -> type
        else -> null
    }
    val updated = try {
        (provider.opt("updatedAt") as? String)?.let { OffsetDateTime.parse(it).toEpochSecond() }
            ?.takeIf { it in 1..LAST_SECOND }
    } catch (_: DateTimeParseException) { null }
    val info = provider.optJSONObject("subscriptionInfo")
    val usage = subscriptionUsage(info)
    val expire = info?.optLong("Expire", -1)?.takeIf { it in 1..LAST_SECOND || (it == 0L && usage != null) }
    // Inline.Update only changes its timestamp; it cannot fetch or reload any data.
    val updateKey = source.takeIf { vehicle == "HTTP" || vehicle == "File" }
    return ProxyProvider(name, vehicle, usage, updated, expire, updateKey)
}

internal data class SubscriptionUsage(
    val used: Long, val total: Long?, val remaining: Long? = total?.let { (it - used).coerceAtLeast(0) },
) {
    val percentage: BigDecimal? = total?.let {
        BigDecimal.valueOf(used).movePointRight(2).divide(BigDecimal.valueOf(it), 2, RoundingMode.HALF_UP)
            .stripTrailingZeros()
    }
}

internal fun List<SubscriptionUsage>.quotaSummary(): SubscriptionUsage? {
    var count = 0
    var used = 0L
    var total = 0L
    var remaining = 0L
    for (item in this) {
        val quota = item.total ?: continue
        if (item.used > Long.MAX_VALUE - used || quota > Long.MAX_VALUE - total) return null
        count++
        used += item.used
        total += quota
        // An overrun cannot consume another provider's remaining quota.
        remaining += (quota - item.used).coerceAtLeast(0)
    }
    return if (count > 1) SubscriptionUsage(used, total, remaining) else null
}

internal fun subscriptionUsage(info: JSONObject?): SubscriptionUsage? {
    if (info == null) return null
    fun field(name: String) = if (!info.has(name)) 0L else info.optLong(name, -1)
    val upload = field("Upload")
    val download = field("Download")
    val total = field("Total")
    if (total < 0 || upload < 0 || download < 0 || upload > Long.MAX_VALUE - download) return null
    val used = upload + download
    if (total == 0L && used == 0L) return null
    return SubscriptionUsage(used, total.takeIf { it > 0 })
}
