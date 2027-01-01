package io.github.wxmyyds.proxylink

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
            hook(request).intercept { chain ->
                val replacement = runCatching {
                    val target = chain.thisObject
                    hotspotOverride(type.getInt(target), explicit.get(target) != null, legacy.getBoolean(target)) {
                        getRemotePreferences(HOTSPOT_GROUP).getString(HOTSPOT_SUBNET, null)
                    }?.let { constructor.newInstance(it) }
                }.getOrNull()
                replacement ?: chain.proceed()
            }
        }
    }
}
