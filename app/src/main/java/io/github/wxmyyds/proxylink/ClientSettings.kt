package io.github.wxmyyds.proxylink

import android.content.Context
import android.os.Build
import com.materialkolor.PaletteStyle
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import org.json.JSONObject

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

internal class ClientSettings(context: Context, private val secrets: BackendSecrets = BackendSecrets()) {
    private val prefs = context.getSharedPreferences("client-settings", Context.MODE_PRIVATE)
    private val file = File(context.noBackupFilesDir, "backend-v1.json")

    // One private snapshot: a write must never publish a new endpoint with the old credential.
    fun saveBackend(backend: Backend, secret: String): Unit = backendOperation {
        require(validControllerSecret(secret))
        val record = JSONObject().put("type", backend.type.name).put("protocol", backend.protocol.name)
            .put("host", backend.host).put("port", backend.port)
            .put("secret", if (secret.isEmpty()) JSONObject.NULL else secrets.encrypt(backend, secret))
        val temp = File.createTempFile("backend-", ".tmp", file.parentFile)
        try {
            temp.outputStream().use { out ->
                out.write(record.toString().encodeToByteArray())
                out.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
        if (prefs.contains("port")) prefs.edit().remove("port").apply()
    }

    fun loadBackend(): Backend = backendOperation { readBackend().first }

    fun loadSecret(backend: Backend): String = backendOperation {
        val (saved, record) = readBackend()
        check(saved == backend)
        if (record == null) return@backendOperation "" // Legacy port-only settings.
        val encrypted = record.get("secret")
        if (encrypted === JSONObject.NULL) "" else secrets.decrypt(backend, encrypted as String)
    }

    private fun readBackend(): Pair<Backend, JSONObject?> {
        if (Files.notExists(file.toPath())) {
            return Backend(port = prefs.getInt("port", DEFAULT_PORT)) to null
        }
        // The constructor rejects invalid and non-canonical endpoints, including remote HTTP.
        val record = JSONObject(file.readText())
        val backend = Backend(BackendType.valueOf(record.get("type") as String),
            BackendProtocol.valueOf(record.get("protocol") as String),
            record.get("host") as String, record.get("port") as Int)
        return backend to record
    }

    private companion object {
        // Serialize file replacement and first-time key generation across model instances.
        inline fun <T> backendOperation(block: () -> T): T = synchronized(this) {
            try {
                block()
            } catch (_: Exception) {
                // JSON and provider exceptions can include the input; never surface their messages.
                throw IOException("无法读写后端设置")
            }
        }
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
