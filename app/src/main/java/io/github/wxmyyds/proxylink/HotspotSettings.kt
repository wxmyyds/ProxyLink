package io.github.wxmyyds.proxylink

import android.content.Context
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow

internal data class HotspotState(
    val subnet: String = "",
    val saving: Boolean = false,
    val failed: Boolean = false,
    val message: String = "",
)

// The service may bind before the activity or after a local edit. Register once per process.
internal object HotspotService : XposedServiceHelper.OnServiceListener {
    val connection = MutableStateFlow<XposedService?>(null)
    init { XposedServiceHelper.registerListener(this) }

    override fun onServiceBind(service: XposedService) { connection.value = service }
    override fun onServiceDied(service: XposedService) { connection.compareAndSet(service, null) }
}

internal class HotspotSettings(context: Context) {
    private val prefs = context.getSharedPreferences(HOTSPOT_GROUP, Context.MODE_PRIVATE)
    val subnet get() = prefs.getString(HOTSPOT_SUBNET, "").orEmpty()

    // An empty string is an explicit reset, not a missing value to be replaced with a sample.
    @Synchronized fun save(value: String): HotspotState {
        val previous = prefs.getString(HOTSPOT_SUBNET, null)
        if (!prefs.edit().putString(HOTSPOT_SUBNET, value).commit()) {
            // SharedPreferences updates its memory map even when the disk commit fails.
            prefs.edit().putString(HOTSPOT_SUBNET, previous).commit()
            return HotspotState(previous.orEmpty(), failed = true, message = "网段保存失败，请重试")
        }
        return publish()
    }

    @Synchronized fun publish(): HotspotState {
        if (!prefs.contains(HOTSPOT_SUBNET)) return HotspotState()
        val value = subnet
        val sent = runCatching {
            HotspotService.connection.value?.getRemotePreferences(HOTSPOT_GROUP)?.edit()
                ?.putString(HOTSPOT_SUBNET, value)?.commit() == true
        }.getOrDefault(false)
        return HotspotState(value, message = when {
            !sent -> "已保存到本机，尚未同步到 LSP。请启用模块后重新打开应用。"
            value.isEmpty() -> "已同步，重新开启热点后由系统分配网段。"
            else -> "已同步到 LSP，重新开启热点后生效。"
        })
    }
}
