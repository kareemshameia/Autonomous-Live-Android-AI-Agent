package com.skydroid.agent.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.skydroid.agent.brain.BrainConfig
import com.skydroid.agent.brain.BrainProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.vaultDataStore by preferencesDataStore(name = "skydroid_key_vault")

data class VaultSettings(
    val hasApiKey: Boolean = false,
    val maskedKeyPreview: String = "",
    val provider: BrainProvider = BrainProvider.GEMINI_LIVE,
    val modelId: String = BrainConfig.DEFAULT_GEMINI_LIVE_MODEL,
    val idleDisconnectSeconds: Long = 55L
)

/**
 * Android Keystore AES-256-GCM encrypted API key vault and brain configuration store.
 * Plaintext API keys are never persisted to disk and never logged.
 */
class KeyVault(private val context: Context) {

    val settingsFlow: Flow<VaultSettings> = context.vaultDataStore.data.map { prefs ->
        val encrypted = prefs[KEY_API_CIPHERTEXT]
        val preview = prefs[KEY_API_MASKED_PREVIEW].orEmpty()
        val providerId = prefs[KEY_PROVIDER_ID] ?: BrainProvider.GEMINI_LIVE.id
        val provider = BrainProvider.entries.firstOrNull { it.id == providerId } ?: BrainProvider.GEMINI_LIVE
        val modelId = prefs[KEY_MODEL_ID] ?: BrainConfig.DEFAULT_GEMINI_LIVE_MODEL
        val idleSeconds = (prefs[KEY_IDLE_SECONDS] ?: 55L).coerceIn(45L, 60L)
        VaultSettings(
            hasApiKey = !encrypted.isNullOrBlank(),
            maskedKeyPreview = preview,
            provider = provider,
            modelId = modelId,
            idleDisconnectSeconds = idleSeconds
        )
    }

    suspend fun saveApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isBlank()) {
            clearApiKey()
            return
        }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))

        val masked = if (trimmed.length >= 8) {
            "${trimmed.take(4)}••••••••${trimmed.takeLast(4)}"
        } else {
            "••••••••"
        }

        context.vaultDataStore.edit { prefs ->
            prefs[KEY_API_CIPHERTEXT] = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
            prefs[KEY_API_IV] = Base64.encodeToString(iv, Base64.NO_WRAP)
            prefs[KEY_API_MASKED_PREVIEW] = masked
        }
    }

    suspend fun loadApiKey(): String? {
        val prefs = context.vaultDataStore.data.first()
        val ctB64 = prefs[KEY_API_CIPHERTEXT] ?: return null
        val ivB64 = prefs[KEY_API_IV] ?: return null
        return try {
            val ciphertext = Base64.decode(ctB64, Base64.NO_WRAP)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun clearApiKey() {
        context.vaultDataStore.edit { prefs ->
            prefs.remove(KEY_API_CIPHERTEXT)
            prefs.remove(KEY_API_IV)
            prefs.remove(KEY_API_MASKED_PREVIEW)
        }
    }

    suspend fun saveProvider(provider: BrainProvider) {
        context.vaultDataStore.edit { prefs ->
            prefs[KEY_PROVIDER_ID] = provider.id
        }
    }

    suspend fun saveModelId(modelId: String) {
        val clean = modelId.trim().ifBlank { BrainConfig.DEFAULT_GEMINI_LIVE_MODEL }
        context.vaultDataStore.edit { prefs ->
            prefs[KEY_MODEL_ID] = clean
        }
    }

    suspend fun saveIdleDisconnectSeconds(seconds: Long) {
        context.vaultDataStore.edit { prefs ->
            prefs[KEY_IDLE_SECONDS] = seconds.coerceIn(45L, 60L)
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "skydroid_gemini_key_aes256_gcm"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private val KEY_API_CIPHERTEXT = stringPreferencesKey("api_key_ct")
        private val KEY_API_IV = stringPreferencesKey("api_key_iv")
        private val KEY_API_MASKED_PREVIEW = stringPreferencesKey("api_key_masked")
        private val KEY_PROVIDER_ID = stringPreferencesKey("brain_provider")
        private val KEY_MODEL_ID = stringPreferencesKey("brain_model_id")
        private val KEY_IDLE_SECONDS = longPreferencesKey("idle_disconnect_seconds")
    }
}
