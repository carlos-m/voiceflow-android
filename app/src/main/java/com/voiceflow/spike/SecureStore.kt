package com.voiceflow.spike

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Guarda la clave de API cifrada con Android Keystore (AES-256-GCM).
 * No usa SharedPreferences en claro, no la registra en logcat y no la incluye en backups.
 */
object SecureStore {
    private const val PREFS = "voiceflow_secure"
    private const val KEY_PREFIX = "api_key_"
    private const val LEGACY_KEY = "opencode_api_key"
    private const val ALIAS = "voiceflow_ai_key_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    fun save(
        context: Context,
        value: String,
        providerId: String = Prefs.aiProvider(context),
    ): Boolean {
        if (value.isBlank()) return false
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
            val blob = ByteArray(1 + iv.size + encrypted.size)
            blob[0] = iv.size.toByte()
            System.arraycopy(iv, 0, blob, 1, iv.size)
            System.arraycopy(encrypted, 0, blob, 1 + iv.size, encrypted.size)
            val encoded = Base64.encodeToString(blob, Base64.NO_WRAP)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PREFIX + providerId, encoded).apply()
            SpikeLog.log("Clave de IA guardada cifrada para $providerId (Android Keystore)")
            true
        } catch (t: Throwable) {
            SpikeLog.log("ERROR guardando clave de IA: ${t.javaClass.simpleName}")
            false
        }
    }

    fun load(
        context: Context,
        providerId: String = Prefs.aiProvider(context),
    ): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var encoded = prefs.getString(KEY_PREFIX + providerId, null)
        if (encoded.isNullOrBlank() && providerId == AiProviders.OPEN_CODE) {
            encoded = prefs.getString(LEGACY_KEY, null)
        }
        if (encoded.isNullOrBlank()) return null
        return try {
            val blob = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLength = blob[0].toInt() and 0xff
            require(ivLength in 12..16) { "IV inválido" }
            require(blob.size > 1 + ivLength) { "Blob inválido" }
            val iv = blob.copyOfRange(1, 1 + ivLength)
            val encrypted = blob.copyOfRange(1 + ivLength, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        } catch (t: Throwable) {
            SpikeLog.log("No se pudo descifrar la clave de IA de $providerId; se borra")
            clear(context, providerId)
            null
        }
    }

    fun hasKey(
        context: Context,
        providerId: String = Prefs.aiProvider(context),
    ): Boolean = load(context, providerId)?.isNotBlank() == true

    fun clear(
        context: Context,
        providerId: String = Prefs.aiProvider(context),
    ) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PREFIX + providerId)
        if (providerId == AiProviders.OPEN_CODE) editor.remove(LEGACY_KEY)
        editor.apply()
        SpikeLog.log("Clave de IA borrada para $providerId")
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKey()
    }
}
