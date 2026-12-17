package com.smdaf.app.feature.feedback

data class FeedbackChoice(val code: String, val label: String)

val FEEDBACK_TYPES = listOf(
    FeedbackChoice("bug", "功能异常"), FeedbackChoice("suggestion", "功能建议"), FeedbackChoice("other", "其他"),
)
val FEEDBACK_CATEGORIES = listOf(
    FeedbackChoice("general", "综合体验"), FeedbackChoice("playback", "播放"), FeedbackChoice("account", "账号"),
    FeedbackChoice("discover", "发现与搜索"), FeedbackChoice("other", "其他"),
)
val FEEDBACK_SUBCATEGORIES = mapOf(
    "general" to listOf(FeedbackChoice("ui", "界面与交互"), FeedbackChoice("performance", "流畅度与性能"), FeedbackChoice("stability", "闪退与稳定性")),
    "playback" to listOf(FeedbackChoice("playback_error", "无法播放"), FeedbackChoice("audio", "声音与音量"), FeedbackChoice("quality", "画质与清晰度"), FeedbackChoice("subtitle", "字幕")),
    "account" to listOf(FeedbackChoice("login", "登录与退出"), FeedbackChoice("data_sync", "数据同步")),
    "discover" to listOf(FeedbackChoice("recommendation", "推荐内容"), FeedbackChoice("search", "搜索")),
)

const val MAX_CONTENT_CHARS = 4000
const val MAX_CONTACT_CHARS = 200

data class FeedbackAutoInfo(val appVersion: String, val device: String, val platform: String, val clientId: String)
data class FeedbackDraft(val type: String, val category: String?, val subcategory: String?, val content: String, val contact: String?)

sealed interface FeedbackResult {
    data class Success(val id: Long?) : FeedbackResult
    data class Failure(val message: String) : FeedbackResult
}
