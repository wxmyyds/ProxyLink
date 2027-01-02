package io.github.wxmyyds.proxylink

import android.net.IpPrefix
import android.net.LinkAddress
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

// Runs only in the tethering module. IpServer feeds this LinkAddress to both netd and DHCP.
class HotspotHook : XposedModule() {
    override fun onPackageReady(param: PackageReadyParam) {
        when (param.packageName) {
            "com.android.networkstack.tethering", "com.android.networkstack.tethering.inprocess",
            "com.google.android.networkstack.tethering", "com.google.android.networkstack.tethering.inprocess" -> Unit
            else -> return
        }
        // Never turn a vendor API difference, unavailable framework or invalid preference into
        // a tethering failure. In particular, call the original outside our exception handler.
        runCatching {
            val server = param.classLoader.loadClass("android.net.ip.IpServer")
            val request = server.getDeclaredMethod("requestIpv4Address", Integer.TYPE, java.lang.Boolean.TYPE)
            if (request.returnType != LinkAddress::class.java) return
            val type = server.getDeclaredField("mInterfaceType").apply { isAccessible = true }
            val explicit = server.getDeclaredField("mStaticIpv4ServerAddr").apply { isAccessible = true }
            val legacy = server.getDeclaredField("mUsingLegacyDhcp").apply { isAccessible = true }
            val constructor = LinkAddress::class.java.getDeclaredConstructor(String::class.java)
            val owner = server.getDeclaredField("mPrivateAddressCoordinator").apply { isAccessible = true }
            val coordinator = owner.type
            val cache = coordinator.getDeclaredField("mCachedAddresses").apply { isAccessible = true }
            val key = param.classLoader.loadClass(coordinator.name + "\$AddressKey")
                .getDeclaredConstructor(Integer.TYPE, Integer.TYPE).apply { isAccessible = true }
            val conflict = coordinator.getDeclaredMethod("getConflictPrefix", IpPrefix::class.java)
                .apply { isAccessible = true }
            hook(request).intercept { chain ->
                // A false useLastAddress is a request to replace a conflicting prefix, not a start.
                val candidate = runCatching {
                    if (chain.getArg(1) != true) return@runCatching null
                    val target = chain.thisObject
                    val gateway = hotspotOverride(type.getInt(target), explicit.get(target) != null, legacy.getBoolean(target)) {
                        getRemotePreferences(HOTSPOT_GROUP).getString(HOTSPOT_SUBNET, null)
                    } ?: return@runCatching null
                    val address = constructor.newInstance(gateway)
                    val prefix = IpPrefix(address.address, address.prefixLength)
                    val manager = owner.get(target)
                    @Suppress("UNCHECKED_CAST")
                    val addresses = cache.get(manager) as MutableMap<Any, LinkAddress>
                    val slot = key.newInstance(0, chain.getArg(0))
                    if (conflict.invoke(manager, prefix) != null) return@runCatching null
                    addresses to (slot to address)
                }.getOrNull() ?: return@intercept chain.proceed()
                // AOSP registers the server and reads its live prefix for conflict notifications.
                // Don't leave a custom address in the last-address cache after a user reset.
                withHotspotCandidate(candidate.first, candidate.second.first, candidate.second.second) {
                    chain.proceed()
                }
            }
        }
    }
}
