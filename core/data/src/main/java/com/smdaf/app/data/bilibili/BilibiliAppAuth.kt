package com.smdaf.app.data.bilibili

import android.webkit.CookieManager
import com.smdaf.app.core.security.BilibiliAppSession
import com.smdaf.app.core.security.BilibiliAppSessionStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.TreeMap

/** App/TV 端二维码授权初始化结果：支持在应用内 WebView 直接打开 `confirmUrl` 点击确认，或跳转 B 站 App。 */
data class BilibiliAppQrAuth(
    val authCode: String,
    val confirmUrl: String,
)

/** OAuth 授权成功后伴随下发的 Web Cookie 字段。 */
data class BilibiliAuthCookie(
    val name: String,
    val value: String,
    val expiresEpochSeconds: Long = 0L,
    val httpOnly: Boolean = false,
)

/** 轮询 App/TV 端授权结果。 */
sealed interface BilibiliAppAuthPollResult {
    data object Pending : BilibiliAppAuthPollResult
    data object Expired : BilibiliAppAuthPollResult
    data class Failed(val message: String) : BilibiliAppAuthPollResult
    data class Success(
        val session: BilibiliAppSession,
        val webCookies: List<BilibiliAuthCookie>,
        val cookieDomains: List<String>,
    ) : BilibiliAppAuthPollResult
}

/** B 站移动端 / TV 端标准 MD5 `sign` 签名器。 */
internal object BilibiliAppSigner {
    const val TV_APP_KEY = "4409e2ce8ffd12b8"
    const val TV_APP_SEC = "59b43e04ad6965f34319062b478f83dd"

    fun sign(
        params: Map<String, String>,
        appKey: String = TV_APP_KEY,
        appSec: String = TV_APP_SEC,
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
    ): Map<String, String> {
        val sorted = TreeMap<String, String>()
        params.forEach { (k, v) ->
            if (k != "sign") sorted[k] = v
        }
        sorted["appkey"] = appKey
        sorted.putIfAbsent("ts", nowSeconds.toString())
        val query = sorted.entries.joinToString("&") { (k, v) ->
            "${encode(k)}=${encode(v)}"
        }
        val sign = md5Hex(query + appSec)
        val out = LinkedHashMap<String, String>(sorted.size + 1)
        out.putAll(sorted)
        out["sign"] = sign
        return out
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~")

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val i = b.toInt() and 0xFF
                if (i < 16) append('0')
                append(i.toString(16))
            }
        }
    }
}

/**
 * B 站内嵌 App/TV 端 OAuth 登录服务：
 * - 通过 `passport-tv-login/qrcode/auth_code` 申请授权链接，用户在内嵌 WebView（或 B 站 App）确认后，
 *   轮询 `/qrcode/poll` 一次性获取 `access_key` + `refresh_token` + Web `cookie_info`；
 * - 成功后自动将 `access_key` 加密落盘到 `BilibiliAppSessionStorage`，并把 Web Cookie 写入 `CookieManager`。
 */
class BilibiliAppAuth(
    private val client: OkHttpClient,
    private val json: Json,
    private val sessionStore: BilibiliAppSessionStorage,
    private val cookieSink: (List<BilibiliAuthCookie>, List<String>) -> Unit = ::writeToAndroidCookieManager,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val appApiBaseUrl: String = "https://app.bilibili.com",
) {
    suspend fun requestQrAuth(): BilibiliAppQrAuth = withContext(Dispatchers.IO) {
        val signed = BilibiliAppSigner.sign(
            params = mapOf("local_id" to "0"),
            nowSeconds = nowSeconds(),
        )
        val root = postForm(
            url = "https://passport.bilibili.com/x/passport-tv-login/qrcode/auth_code",
            form = signed,
        )
        parseQrAuthResponse(root)
    }

    suspend fun pollQrAuth(authCode: String): BilibiliAppAuthPollResult = withContext(Dispatchers.IO) {
        val cleanCode = authCode.trim()
        if (cleanCode.isEmpty()) {
            return@withContext BilibiliAppAuthPollResult.Failed("无效的授权码")
        }
        val signed = BilibiliAppSigner.sign(
            params = mapOf(
                "auth_code" to cleanCode,
                "local_id" to "0",
            ),
            nowSeconds = nowSeconds(),
        )
        val root = postForm(
            url = "https://passport.bilibili.com/x/passport-tv-login/qrcode/poll",
            form = signed,
        )
        val result = parsePollResponse(root, nowSeconds())
        if (result is BilibiliAppAuthPollResult.Success) {
            sessionStore.save(result.session)
            if (result.webCookies.isNotEmpty()) {
                cookieSink(result.webCookies, result.cookieDomains)
            }
        }
        result
    }

    fun hasAppSession(): Boolean = sessionStore.hasValidSession(nowSeconds())

    fun clearAppSession() {
        sessionStore.clear()
    }

    /**
     * B 站 App 端视频点踩 / 取消点踩（Web 端无点踩接口，必须走 `app.bilibili.com/x/v2/view/dislike` + `access_key` 签名）：
     * 参数语义：`dislike = "0"` 表示执行点踩，`"1"` 表示取消点踩。
     */
    suspend fun dislikeVideo(aid: Long, dislike: Boolean) = withContext(Dispatchers.IO) {
        require(aid > 0L) { "缺少有效的视频 AV 号" }
        val session = sessionStore.read()?.takeIf { it.isUsable(nowSeconds()) }
            ?: throw LoginRequiredException("视频点踩需要完成 App 端授权，请重新登录 B 站")
        val signed = BilibiliAppSigner.sign(
            params = mapOf(
                "access_key" to session.accessKey,
                "aid" to aid.toString(),
                "dislike" to if (dislike) "0" else "1",
                "mobi_app" to "android",
                "platform" to "android",
            ),
            nowSeconds = nowSeconds(),
        )
        val root = postForm(
            url = "${appApiBaseUrl.trimEnd('/')}/x/v2/view/dislike",
            form = signed,
        )
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            if (code == -101 || code == -111 || code == -2) {
                throw LoginRequiredException("App 端授权已失效，请重新登录 B 站")
            }
            if (code == 65006 && dislike) return@withContext
            val msg = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            throw BilibiliApiException(msg.ifBlank { "点踩操作失败（$code）" }, code)
        }
    }

    private fun postForm(url: String, form: Map<String, String>): JsonObject {
        val body = FormBody.Builder().apply {
            form.forEach { (k, v) -> add(k, v) }
        }.build()
        val request = Request.Builder()
            .url(url)
            .post(body)
            .header("User-Agent", APP_AUTH_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val raw = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw BilibiliApiException("授权接口返回 HTTP ${response.code}")
                }
                response.body?.string().orEmpty()
            }
        } catch (error: IOException) {
            throw BilibiliApiException("网络连接失败，请稍后重试", cause = error)
        }
        return try {
            json.parseToJsonElement(raw).jsonObject
        } catch (error: Exception) {
            throw BilibiliApiException("无法解析授权响应", cause = error)
        }
    }

    internal companion object {
        private const val APP_AUTH_USER_AGENT =
            "Mozilla/5.0 BiliDroid/7.74.0 (bbcallen@gmail.com) os/android model/Pixel mobi_app/android build/7740200 channel/master innerVer/7740200 osVer/14 network/2"
        private const val CODE_PENDING = 86039
        private const val CODE_EXPIRED = 86038
        private const val CODE_EXPIRED_ALT = 86090

        internal fun parseQrAuthResponse(root: JsonObject): BilibiliAppQrAuth {
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            if (code != 0) {
                val msg = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                throw BilibiliApiException(msg.ifBlank { "申请 App 端授权码失败（$code）" }, code)
            }
            val data = root["data"] as? JsonObject
                ?: throw BilibiliApiException("授权响应缺少 data 字段")
            val authCode = data["auth_code"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val url = data["url"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            if (authCode.isEmpty() || url.isEmpty()) {
                throw BilibiliApiException("授权链接生成失败，请重试")
            }
            return BilibiliAppQrAuth(authCode = authCode, confirmUrl = url)
        }

        internal fun parsePollResponse(
            root: JsonObject,
            nowEpochSeconds: Long,
        ): BilibiliAppAuthPollResult {
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            return when (code) {
                CODE_PENDING, CODE_EXPIRED_ALT -> BilibiliAppAuthPollResult.Pending
                CODE_EXPIRED -> BilibiliAppAuthPollResult.Expired
                0 -> {
                    val data = root["data"] as? JsonObject
                        ?: return BilibiliAppAuthPollResult.Failed("授权数据为空")
                    val tokenInfo = (data["token_info"] as? JsonObject) ?: data
                    val accessKey = tokenInfo["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                    if (accessKey.isEmpty()) {
                        return BilibiliAppAuthPollResult.Failed("未返回 access_key")
                    }
                    val refreshToken = tokenInfo["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                    val mid = tokenInfo["mid"]?.jsonPrimitive?.longOrNull
                        ?: data["mid"]?.jsonPrimitive?.longOrNull
                        ?: 0L
                    val expiresIn = tokenInfo["expires_in"]?.jsonPrimitive?.longOrNull
                        ?: data["expires_in"]?.jsonPrimitive?.longOrNull
                        ?: 0L
                    val expiresAt = if (expiresIn > 0L) nowEpochSeconds + expiresIn else 0L

                    val cookieInfo = data["cookie_info"] as? JsonObject
                    val cookies = (cookieInfo?.get("cookies") as? JsonArray).orEmpty().mapNotNull { elem ->
                        val obj = elem as? JsonObject ?: return@mapNotNull null
                        val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                        val value = obj["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (name.isEmpty()) return@mapNotNull null
                        BilibiliAuthCookie(
                            name = name,
                            value = value,
                            expiresEpochSeconds = obj["expires"]?.jsonPrimitive?.longOrNull ?: 0L,
                            httpOnly = (obj["http_only"]?.jsonPrimitive?.intOrNull ?: 0) == 1,
                        )
                    }
                    val domains = (cookieInfo?.get("domains") as? JsonArray).orEmpty()
                        .mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                        .ifEmpty { listOf(".bilibili.com") }

                    BilibiliAppAuthPollResult.Success(
                        session = BilibiliAppSession(
                            accessKey = accessKey,
                            refreshToken = refreshToken,
                            mid = mid,
                            expiresAtEpochSeconds = expiresAt,
                        ),
                        webCookies = cookies,
                        cookieDomains = domains,
                    )
                }
                else -> {
                    val msg = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    BilibiliAppAuthPollResult.Failed(msg.ifBlank { "授权状态异常（$code）" })
                }
            }
        }

        private fun writeToAndroidCookieManager(
            cookies: List<BilibiliAuthCookie>,
            domains: List<String>,
        ) {
            runCatching {
                val manager = CookieManager.getInstance()
                manager.setAcceptCookie(true)
                val targetUrls = domains
                    .map { domain ->
                        val clean = domain.trimStart('.')
                        "https://$clean"
                    }
                    .ifEmpty { listOf("https://bilibili.com", "https://www.bilibili.com") }
                    .distinct()
                for (cookie in cookies) {
                    val domainAttr = domains.firstOrNull { it.contains("bilibili.com") } ?: ".bilibili.com"
                    val header = buildString {
                        append(cookie.name)
                        append('=')
                        append(cookie.value)
                        append("; Domain=")
                        append(domainAttr)
                        append("; Path=/; Secure")
                        if (cookie.httpOnly) append("; HttpOnly")
                    }
                    targetUrls.forEach { url -> manager.setCookie(url, header) }
                }
                manager.flush()
            }
        }
    }
}
