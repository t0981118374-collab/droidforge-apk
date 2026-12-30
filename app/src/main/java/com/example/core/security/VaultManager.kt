package com.example.core.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.BuildConfig
import com.example.model.GeminiApiKeyEntry
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed AES-256-GCM credential vault backed by AndroidKeyStore.
 * Supports storing multiple Gemini API keys plus GitHub and Spawndroid tokens.
 */
class VaultManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existingEntry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existingEntry != null) {
            return existingEntry.secretKey
        }
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val buffer = ByteBuffer.allocate(4 + iv.size + encrypted.size)
        buffer.putInt(iv.size)
        buffer.put(iv)
        buffer.put(encrypted)
        return Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
    }

    private fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        return runCatching {
            val raw = Base64.decode(cipherText, Base64.NO_WRAP)
            val buffer = ByteBuffer.wrap(raw)
            val ivLength = buffer.int
            if (ivLength <= 0 || ivLength > 32) return ""
            val iv = ByteArray(ivLength)
            buffer.get(iv)
            val encrypted = ByteArray(buffer.remaining())
            buffer.get(encrypted)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun saveKeys(geminiKey: String, githubToken: String, spawndroidKey: String) {
        val trimmedGemini = geminiKey.trim()
        val currentList = getGeminiKeys().toMutableList()
        var activeId = getActiveGeminiKeyId()
        if (trimmedGemini.isNotEmpty()) {
            val existingIdx = currentList.indexOfFirst { it.id == activeId }
            if (existingIdx >= 0) {
                currentList[existingIdx] = currentList[existingIdx].copy(apiKey = trimmedGemini)
            } else {
                val created = GeminiApiKeyEntry(
                    id = UUID.randomUUID().toString().take(8),
                    label = "Key #1",
                    apiKey = trimmedGemini
                )
                currentList.add(created)
                activeId = created.id
            }
            saveGeminiKeys(currentList, activeId)
        }
        prefs.edit()
            .putString(KEY_GITHUB, encrypt(githubToken.trim()))
            .putString(KEY_SPAWNDROID, encrypt(spawndroidKey.trim()))
            .apply()
    }

    fun saveGeminiKeys(keys: List<GeminiApiKeyEntry>, activeKeyId: String?) {
        val arr = JSONArray()
        keys.forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("label", entry.label)
                    put("apiKey", entry.apiKey)
                }
            )
        }
        val activeKey = keys.firstOrNull { it.id == activeKeyId }?.apiKey
            ?: keys.firstOrNull()?.apiKey.orEmpty()
        prefs.edit()
            .putString(KEY_GEMINI_LIST, encrypt(arr.toString()))
            .putString(KEY_ACTIVE_GEMINI_ID, activeKeyId ?: keys.firstOrNull()?.id.orEmpty())
            .putString(KEY_GEMINI, encrypt(activeKey))
            .apply()
    }

    fun savePlatformTokens(githubToken: String, spawndroidKey: String) {
        prefs.edit()
            .putString(KEY_GITHUB, encrypt(githubToken.trim()))
            .putString(KEY_SPAWNDROID, encrypt(spawndroidKey.trim()))
            .apply()
    }

    fun setAutoRotateGeminiKeys(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ROTATE, enabled).apply()
    }

    fun isAutoRotateGeminiKeys(): Boolean = prefs.getBoolean(KEY_AUTO_ROTATE, true)

    fun getGeminiKeys(): List<GeminiApiKeyEntry> {
        val defaultEnvKey = getDefaultGeminiApi1()
        val defaultEntry = if (defaultEnvKey.isNotBlank() && !isDefaultGeminiDismissed()) {
            GeminiApiKeyEntry(
                id = DEFAULT_GEMINI_KEY_ID,
                label = "GEMINI_API_1 (Mặc định)",
                apiKey = defaultEnvKey
            )
        } else {
            null
        }

        val encryptedList = prefs.getString(KEY_GEMINI_LIST, "").orEmpty()
        if (encryptedList.isNotEmpty()) {
            val rawJson = decrypt(encryptedList)
            if (rawJson.isNotBlank()) {
                val parsed = runCatching {
                    val arr = JSONArray(rawJson)
                    buildList {
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            add(
                                GeminiApiKeyEntry(
                                    id = obj.getString("id"),
                                    label = obj.optString("label", "Key #${i + 1}"),
                                    apiKey = obj.getString("apiKey")
                                )
                            )
                        }
                    }
                }.getOrNull()
                if (!parsed.isNullOrEmpty()) {
                    return if (defaultEntry != null && parsed.none { it.id == DEFAULT_GEMINI_KEY_ID || it.apiKey == defaultEnvKey }) {
                        parsed + defaultEntry
                    } else {
                        parsed
                    }
                }
            }
        }
        // Migrate legacy single key if present
        val single = decrypt(prefs.getString(KEY_GEMINI, "").orEmpty())
        if (single.isNotBlank()) {
            val migrated = listOf(GeminiApiKeyEntry(id = "default_key", label = "Key #1", apiKey = single))
            return if (defaultEntry != null && single != defaultEnvKey) migrated + defaultEntry else migrated
        }
        // Fallback to GEMINI_API_1 injected via Secrets Gradle Plugin / BuildConfig
        return listOfNotNull(defaultEntry)
    }

    fun getDefaultGeminiApi1(): String {
        val candidate = BuildConfig.GEMINI_API_1.trim()
        return if (candidate.isNotBlank() && candidate != PLACEHOLDER_GEMINI_API_1) {
            candidate
        } else {
            ""
        }
    }

    fun dismissDefaultGeminiKey() {
        prefs.edit().putBoolean(KEY_DEFAULT_GEMINI_DISMISSED, true).apply()
    }

    fun isDefaultGeminiDismissed(): Boolean =
        prefs.getBoolean(KEY_DEFAULT_GEMINI_DISMISSED, false)

    fun getActiveGeminiKeyId(): String? {
        val saved = prefs.getString(KEY_ACTIVE_GEMINI_ID, "").orEmpty()
        val keys = getGeminiKeys()
        return if (keys.any { it.id == saved }) saved else keys.firstOrNull()?.id
    }

    fun getGeminiApiKey(): String {
        val keys = getGeminiKeys()
        val activeId = getActiveGeminiKeyId()
        return keys.firstOrNull { it.id == activeId }?.apiKey
            ?: keys.firstOrNull()?.apiKey
            ?: decrypt(prefs.getString(KEY_GEMINI, "").orEmpty()).ifBlank {
                if (!isDefaultGeminiDismissed()) getDefaultGeminiApi1() else ""
            }
    }

    fun getGithubToken(): String {
        if (prefs.contains(KEY_GITHUB)) {
            return decrypt(prefs.getString(KEY_GITHUB, "").orEmpty())
        }
        return getDefaultGithubToken()
    }

    fun getDefaultGithubToken(): String {
        val candidate = BuildConfig.DEFAULT_GITHUB_TOKEN.trim()
        return if (candidate.isNotBlank() && candidate != PLACEHOLDER_GITHUB_TOKEN) {
            candidate
        } else {
            ""
        }
    }

    fun isUsingDefaultGithubToken(): Boolean =
        !prefs.contains(KEY_GITHUB) && getDefaultGithubToken().isNotBlank()

    fun getSpawndroidApiKey(): String = decrypt(prefs.getString(KEY_SPAWNDROID, "").orEmpty())

    companion object {
        const val DEFAULT_GEMINI_KEY_ID = "env_gemini_api_1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "droidforge_vault_aes256_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "droidforge_encrypted_vault"
        private const val KEY_GEMINI = "enc_gemini_api_key"
        private const val KEY_GEMINI_LIST = "enc_gemini_api_key_list"
        private const val KEY_ACTIVE_GEMINI_ID = "active_gemini_key_id"
        private const val KEY_DEFAULT_GEMINI_DISMISSED = "default_gemini_api_1_dismissed"
        private const val KEY_AUTO_ROTATE = "auto_rotate_gemini_keys"
        private const val KEY_GITHUB = "enc_github_token"
        private const val KEY_SPAWNDROID = "enc_spawndroid_api_key"
        private const val PLACEHOLDER_GITHUB_TOKEN = "MY_DEFAULT_GITHUB_TOKEN"
        private const val PLACEHOLDER_GEMINI_API_1 = "MY_GEMINI_API_1"
    }
}
