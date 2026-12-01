package com.smdaf.app.data.bilibili

import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant

data class WbiKeys(
    val imgKey: String,
    val subKey: String,
    val fetchedAtEpochSeconds: Long,
)

/** B 站 Web WBI 参数签名器与轻量会话标识缓存。 */
class WbiSigner(
    private val ttlSeconds: Long = 1_800L,
    private val nowEpochSeconds: () -> Long = { Instant.now().epochSecond },
) {
    @Volatile
    private var cachedKeys: WbiKeys? = null

    @Volatile
    var buvid3: String = ""
        private set

    fun currentKeysOrNull(): WbiKeys? {
        val current = cachedKeys ?: return null
        val age = nowEpochSeconds() - current.fetchedAtEpochSeconds
        return if (age in 0 until ttlSeconds) current else null
    }

    fun updateFromNav(nav: NavData): WbiKeys? {
        val imgKey = extractKeyFromUrl(nav.wbiImgUrl)
        val subKey = extractKeyFromUrl(nav.wbiSubUrl)
        if (imgKey.isBlank() || subKey.isBlank()) return null
        val keys = WbiKeys(
            imgKey = imgKey,
            subKey = subKey,
            fetchedAtEpochSeconds = nowEpochSeconds(),
        )
        cachedKeys = keys
        return keys
    }

    fun updateBuvid3(value: String) {
        if (value.isNotBlank()) buvid3 = value
    }

    fun invalidateKeys() {
        cachedKeys = null
    }

    fun clear() {
        cachedKeys = null
        buvid3 = ""
    }

    fun sign(params: Map<String, String>, keys: WbiKeys): Map<String, String> {
        val mixin = mixinKey(keys.imgKey, keys.subKey)
        if (mixin.isBlank()) return params
        val cleaned = LinkedHashMap<String, String>(params.size + 2)
        params.forEach { (key, value) ->
            if (key != "wts" && key != "w_rid") {
                cleaned[key] = value.filterNot { it in EXCLUDED_VALUE_CHARS }
            }
        }
        cleaned["wts"] = nowEpochSeconds().toString()
        val sorted = cleaned.toSortedMap()
        val query = sorted.entries.joinToString("&") { (key, value) ->
            "${percentEncode(key)}=${percentEncode(value)}"
        }
        val wRid = md5Hex(query + mixin)
        val signed = LinkedHashMap<String, String>(sorted.size + 1)
        signed.putAll(sorted)
        signed["w_rid"] = wRid
        return signed
    }

    companion object {
        private const val EXCLUDED_VALUE_CHARS = "!'()*"

        private val MIXIN_KEY_ENC_TAB = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
        )

        fun extractKeyFromUrl(url: String): String {
            val fileName = url.substringAfterLast('/', "").substringBefore('?')
            return fileName.substringBefore('.', "").trim()
        }

        fun mixinKey(imgKey: String, subKey: String): String {
            val combined = imgKey + subKey
            if (combined.isEmpty()) return ""
            return buildString(32) {
                for (index in MIXIN_KEY_ENC_TAB) {
                    if (index < combined.length) append(combined[index])
                    if (length == 32) break
                }
            }
        }

        private fun percentEncode(value: String): String =
            URLEncoder.encode(value, Charsets.UTF_8.name())
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~")

        private fun md5Hex(input: String): String {
            val digest = MessageDigest.getInstance("MD5")
                .digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
