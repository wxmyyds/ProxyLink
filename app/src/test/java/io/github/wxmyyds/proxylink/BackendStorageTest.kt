package io.github.wxmyyds.proxylink

import java.io.File
import java.io.IOException
import java.util.UUID
import javax.crypto.KeyGenerator
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackendStorageTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("client-settings", 0)
    private val file get() = File(app.noBackupFilesDir, "backend-v1.json")
    private val backend = Backend(BackendType.SING_BOX, BackendProtocol.HTTPS, "127.0.0.1", 9443)
    private val secret = UUID.randomUUID().toString()
    private val key = KeyGenerator.getInstance("AES").run { init(256); generateKey() }
    private fun settings() = ClientSettings(app, BackendSecrets { key })

    @Test fun restartRestoresEndpointAndCiphertextWithoutSavingPlaintext() {
        val initial = settings()
        initial.appearance = Appearance(mode = ThemeMode.DARK)
        initial.saveBackend(backend, secret)
        val first = file.readText()
        assertFalse(first.contains(secret))
        assertFalse(prefs.all.toString().contains(secret))
        val reopened = settings()
        assertEquals(ThemeMode.DARK, reopened.appearance.mode)
        assertEquals(backend, reopened.loadBackend())
        assertTrue(reopened.loadSecret(backend) == secret)
        reopened.saveBackend(backend, secret)
        assertNotEquals(first, file.readText())
        assertTrue(settings().loadSecret(backend) == secret)
    }

    @Test fun changingAnyEndpointFieldRejectsTheOldCredentialEvenIfTheFileIsEdited() {
        val settings = settings()
        settings.saveBackend(backend, secret)
        val original = file.readText()
        for ((field, replacement) in listOf("type" to BackendType.MIHOMO.name,
            "protocol" to BackendProtocol.HTTP.name, "host" to "example.invalid", "port" to 8443)) {
            file.writeText(JSONObject(original).put(field, replacement).toString())
            val changed = settings.loadBackend()
            assertNotEquals(backend, changed)
            assertThrows(IOException::class.java) { settings.loadSecret(changed) }
            assertThrows(IOException::class.java) { settings.loadSecret(backend) }
        }
    }

    @Test fun remoteHttpCannotBeRestoredEvenWithoutAnEncryptedSecret() {
        val settings = settings()
        settings.saveBackend(backend.copy(host = "example.invalid"), "")
        file.writeText(JSONObject(file.readText()).put("protocol", BackendProtocol.HTTP.name).toString())
        assertThrows(IOException::class.java) { settings.loadBackend() }
        assertThrows(IOException::class.java) { settings.loadSecret(Backend()) }
    }

    @Test fun explicitEmptySecretClearsTheCredentialEvenWithoutAKey() {
        settings().saveBackend(backend, secret)
        val unavailable = ClientSettings(app, BackendSecrets { error("unavailable") })
        assertEquals(backend, unavailable.loadBackend())
        assertThrows(IOException::class.java) { unavailable.loadSecret(backend) }
        unavailable.saveBackend(backend, "")
        assertEquals("", unavailable.loadSecret(backend))
        assertTrue(JSONObject(file.readText()).isNull("secret"))
        unavailable.saveBackend(Backend(), "")
        assertEquals(Backend(), settings().loadBackend())
        assertEquals("", settings().loadSecret(Backend()))
        assertThrows(IOException::class.java) { settings().loadSecret(backend) }
    }

    @Test fun lostKeyMissingFieldAndCorruptionNeverBecomeAnonymousCredentials() {
        settings().saveBackend(backend, secret)
        val original = JSONObject(file.readText())
        val wrongKey = KeyGenerator.getInstance("AES").generateKey()
        val reopened = ClientSettings(app, BackendSecrets { create ->
            assertFalse(create)
            wrongKey
        })
        assertThrows(IOException::class.java) { reopened.loadSecret(backend) }
        file.writeText(original.put("secret", "invalid!").toString())
        assertThrows(IOException::class.java) { settings().loadSecret(backend) }
        original.remove("secret")
        file.writeText(original.toString())
        assertThrows(IOException::class.java) { settings().loadSecret(backend) }
    }

    @Test fun invalidLegacyPortAndCorruptEndpointDoNotFallBackToDefaults() {
        assertEquals(Backend(), settings().loadBackend())
        prefs.edit().putInt("port", 65536).commit()
        assertThrows(IOException::class.java) { settings().loadBackend() }
        prefs.edit().putInt("port", 19090).commit()
        val legacy = Backend(port = 19090)
        assertEquals(legacy, settings().loadBackend())
        assertEquals("", settings().loadSecret(legacy))
        settings().saveBackend(backend, secret)
        assertFalse(prefs.contains("port"))
        file.writeText(JSONObject(file.readText()).put("port", 0).toString())
        assertThrows(IOException::class.java) { settings().loadBackend() }
        file.writeText("{")
        assertThrows(IOException::class.java) { settings().loadBackend() }
    }

    @Test fun failedEncryptionPreservesThePreviousPairAndRedactsProviderErrors() {
        settings().saveBackend(backend, secret)
        val old = file.readText()
        val unavailable = ClientSettings(app, BackendSecrets { error(secret) })
        val error = assertThrows(IOException::class.java) { unavailable.saveBackend(Backend(), secret) }
        assertFalse(error.stackTraceToString().contains(secret))
        assertEquals(old, file.readText())
        assertEquals(backend, settings().loadBackend())
        assertTrue(settings().loadSecret(backend) == secret)
    }
}
