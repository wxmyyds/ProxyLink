package io.github.wxmyyds.proxylink

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class LocalNetwork(
    val transport: String,
    val validated: Boolean,
    val metered: Boolean,
    val device: String?,
    val ipv4: String?,
    val ipv6: String?,
    val dns: List<String>,
)

// A snapshot of Android's default link, not a public IP lookup or the proxy's exit address.
internal suspend fun localNetwork(context: Context): LocalNetwork? = withContext(Dispatchers.IO) {
    try {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@withContext null
        val network = manager.activeNetwork ?: return@withContext null
        val caps = manager.getNetworkCapabilities(network) ?: return@withContext null
        val link = manager.getLinkProperties(network)
        val addresses = link?.linkAddresses.orEmpty().map { it.address }
            .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress || it.isAnyLocalAddress }
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "蓝牙"
            else -> "其他网络"
        }
        LocalNetwork(transport, caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED), link?.interfaceName,
            addresses.firstOrNull { it is Inet4Address }?.hostAddress,
            addresses.firstOrNull { it is Inet6Address }?.hostAddress,
            link?.dnsServers.orEmpty().mapNotNull { it.hostAddress })
    } catch (_: SecurityException) {
        null
    }
}
