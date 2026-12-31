package io.github.wxmyyds.proxylink

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val STORE = "AndroidKeyStore"
private const val ALIAS = "proxylink-backend-v1"
private const val IV_BYTES = 12
private const val TAG_BITS = 128
private const val CIPHER = "AES/GCM/NoPadding"

private fun backendKey(create: Boolean): SecretKey {
    val store = KeyStore.getInstance(STORE).apply { load(null) }
    store.getKey(ALIAS, null)?.let { return it as SecretKey }
    check(create) // Never replace a missing key just to read an existing record.
    val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setKeySize(256)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
        init(spec)
        generateKey()
    }
}

internal class BackendSecrets(private val key: (create: Boolean) -> SecretKey = ::backendKey) {
    fun encrypt(backend: Backend, secret: String): String {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key(true)) // Keystore generates a fresh IV for each save.
        cipher.updateAAD(backend.identity.encodeToByteArray())
        val iv = cipher.iv
        check(iv.size == IV_BYTES)
        val bytes = secret.encodeToByteArray()
        return try {
            Base64.getEncoder().encodeToString(iv + cipher.doFinal(bytes))
        } finally {
            bytes.fill(0)
        }
    }

    fun decrypt(backend: Backend, encrypted: String): String {
        val bytes = Base64.getDecoder().decode(encrypted)
        check(bytes.size > IV_BYTES + TAG_BITS / 8)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.updateAAD(backend.identity.encodeToByteArray())
        val clear = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
        return try {
            clear.decodeToString().also { check(it.isNotEmpty() && validControllerSecret(it)) }
        } finally {
            clear.fill(0)
        }
    }
}
