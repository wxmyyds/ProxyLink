package io.github.wxmyyds.proxylink

internal const val HOTSPOT_GROUP = "wifi-hotspot"
internal const val HOTSPOT_SUBNET = "subnet"

internal fun hotspotOverride(type: Int, hasStaticAddress: Boolean, legacyDhcp: Boolean,
                             readSubnet: () -> String?): String? {
    if (type != 0 /* TETHERING_WIFI */ || hasStaticAddress || legacyDhcp) return null
    return readSubnet()?.let(::hotspotGateway)
}

// The coordinator runs synchronously on the tethering thread. Restore its own previous
// preference on return or exception, but don't overwrite a replacement chosen by the system.
internal inline fun <K, V : Any, T> withHotspotCandidate(cache: MutableMap<K, V>, slot: K, value: V, allocate: () -> T): T {
    val previous = cache.put(slot, value)
    try {
        return allocate()
    } finally {
        if (cache[slot] === value) {
            if (previous == null) cache.remove(slot) else cache[slot] = previous
        }
    }
}

// This code is shared with the tethering process. No DNS lookup, app Context or controller state.
internal fun hotspotGateway(cidr: String): String? {
    fun decimal(part: String): Int? = part.toIntOrNull()?.takeIf { it.toString() == part }
    val prefix = decimal(cidr.substringAfter('/', "")) ?: return null
    val parts = cidr.substringBefore('/').split('.')
    if (parts.size != 4) return null
    val ip = parts.map { decimal(it)?.takeIf { value -> value in 0..255 } ?: return null }
    // AOSP DhcpServingParams rejects anything outside this range.
    if (prefix !in 16..30) return null
    if (ip[0] != 10 && !(ip[0] == 172 && ip[1] in 16..31) && !(ip[0] == 192 && ip[1] == 168)) return null
    val address = ip.fold(0) { value, octet -> (value shl 8) or octet }
    val hostMask = (1 shl (32 - prefix)) - 1
    if ((address and hostMask) != 0) return null
    return "${ip[0]}.${ip[1]}.${ip[2]}.${ip[3] + 1}/$prefix"
}
