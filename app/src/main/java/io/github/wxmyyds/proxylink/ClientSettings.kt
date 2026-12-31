package io.github.wxmyyds.proxylink

import android.content.Context
import android.os.Build
import com.materialkolor.PaletteStyle

internal enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

internal val supportsDynamicColor get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
internal val supportsPredictiveBack get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

internal data class Appearance(
    val dynamicColor: Boolean = false,
    val palette: PaletteStyle = PaletteStyle.TonalSpot,
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val predictiveBack: Boolean = true,
)

// Only non-sensitive client preferences belong here. The controller key is session-only.
internal class ClientSettings(context: Context) {
    private val prefs = context.getSharedPreferences("client-settings", Context.MODE_PRIVATE)

    var port: Int
        get() = prefs.getInt("port", DEFAULT_PORT).takeIf { it in CONTROLLER_PORTS } ?: DEFAULT_PORT
        set(value) {
            require(value in CONTROLLER_PORTS)
            prefs.edit().putInt("port", value).apply()
        }

    var appearance: Appearance
        get() {
            val palette = prefs.getString("palette", null)
            val mode = prefs.getString("mode", null)
            return Appearance(
                dynamicColor = supportsDynamicColor && prefs.getBoolean("dynamic", false),
                palette = PaletteStyle.entries.firstOrNull { it.name == palette } ?: PaletteStyle.TonalSpot,
                mode = ThemeMode.entries.firstOrNull { it.name == mode } ?: ThemeMode.SYSTEM,
                predictiveBack = prefs.getBoolean("predictive-back", true),
            )
        }
        set(value) {
            prefs.edit().putBoolean("dynamic", value.dynamicColor)
                .putString("palette", value.palette.name).putString("mode", value.mode.name)
                .putBoolean("predictive-back", value.predictiveBack).apply()
        }
}
