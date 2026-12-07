package com.smdaf.app.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** B 站 App/TV 端 OAuth 会话凭证（用于原生 gRPC PlayView 音视频取流）。 */
@Serializable
data class BilibiliAppSession(
    val accessKey: String,
    val refreshToken: String = "",
    val mid: Long = 0L,
    val expiresAtEpochSeconds: Long = 0L,
) {
    fun isUsable(nowEpochSeconds: Long = System.currentTimeMillis() / 1000L): Boolean {
        if (accessKey.isBlank()) return false
        return expiresAtEpochSeconds <= 0L || nowEpochSeconds < expiresAtEpochSeconds - 300L
    }
}

/** App 会话持久化抽象，便于纯 JVM 单测注入内存替身。 */
interface BilibiliAppSessionStorage {
    fun read(): BilibiliAppSession?
    fun save(session: BilibiliAppSession?)
    fun clear() = save(null)
    fun hasValidSession(nowEpochSeconds: Long = System.currentTimeMillis() / 1000L): Boolean =
        read()?.isUsable(nowEpochSeconds) == true
}

/**
 * 独立于 AI 密钥库的 AndroidKeyStore AES-256-GCM 凭证库：
 * 专用于加密保存 B 站 App 端 `access_key` / `refresh_token`，避免与 `SecretVault(AI_API_KEY)` 耦合。
 */
class BilibiliAppSessionStore(
    context: Context,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
) : BilibiliAppSessionStorage {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    @Volatile
    private var cached: BilibiliAppSession? = null

    @Volatile
    private var initialized: Boolean = false

    override fun read(): BilibiliAppSession? {
        if (initialized) return cached
        synchronized(lock) {
            if (initialized) return cached
            cached = decrypt(prefs.getString(KEY_SESSION, null))
                ?.let { raw -> runCatching { json.decodeFromString<BilibiliAppSession>(raw) }.getOrNull() }
                ?.takeIf { it.accessKey.isNotBlank() }
            initialized = true
            return cached
        }
    }

    override fun save(session: BilibiliAppSession?) {
        synchronized(lock) {
            val clean = session?.takeIf { it.accessKey.isNotBlank() }
            cached = clean
            initialized = true
            if (clean == null) {
                prefs.edit { remove(KEY_SESSION) }
                return
            }
            val encoded = encrypt(json.encodeToString(clean))
            prefs.edit { putString(KEY_SESSION, encoded) }
        }
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String?): String? {
        if (encoded.isNullOrBlank()) return null
        return runCatching {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            if (packed.size <= IV_SIZE) return@runCatching null
            val iv = packed.copyOfRange(0, IV_SIZE)
            val encrypted = packed.copyOfRange(IV_SIZE, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(encrypted).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        return KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        ).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val PREFS_NAME = "smdaf_bili_app_session"
        const val KEY_SESSION = "app_session_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "smdaf-bili-app-session-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
