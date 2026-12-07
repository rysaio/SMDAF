package com.smdaf.app.data.bilibili

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BilibiliEnvelope<T>(
    val code: Int,
    val message: String = "",
    val ttl: Int = 0,
    val data: T? = null,
)

@Serializable
data class NavData(
    @SerialName("isLogin") val isLogin: Boolean = false,
    val uname: String = "",
    val mid: Long = 0,
    val face: String = "",
    val wbiImgUrl: String = "",
    val wbiSubUrl: String = "",
)

@Serializable
data class SearchData(
    val result: List<SearchItemDto> = emptyList(),
    val page: Int = 1,
    @SerialName("numPages") val numberOfPages: Int = 1,
    @SerialName("numResults") val numberOfResults: Int = 0,
)

@Serializable
data class SearchItemDto(
    val type: String = "",
    val aid: Long = 0,
    val bvid: String = "",
    val title: String = "",
    val author: String = "",
    val mid: Long = 0,
    val pic: String = "",
    val upic: String = "",
    val duration: String = "",
    val pubdate: Long = 0,
    val play: Long = 0,
    val danmaku: Long = 0,
    @SerialName("is_union_video") val isUnionVideo: Int = 0,
)

@Serializable
data class VideoViewData(
    val bvid: String,
    val aid: Long,
    val cid: Long,
    val title: String,
    val desc: String = "",
    val pic: String = "",
    val pubdate: Long = 0,
    val duration: Long = 0,
    val owner: OwnerDto,
)

@Serializable
data class OwnerDto(
    val mid: Long = 0,
    val name: String = "",
    val face: String = "",
)

@kotlinx.serialization.Serializable
data class AuthorProfileDto(
    val mid: Long = 0,
    val name: String = "",
    val face: String = "",
    val sign: String = "",
)

@Serializable
data class ReplyData(
    val replies: List<ReplyDto>? = null,
)

@Serializable
data class ReplyDto(
    val rpid: Long,
    val like: Long = 0,
    val ctime: Long = 0,
    val member: ReplyMemberDto,
    val content: ReplyContentDto,
)

@Serializable
data class ReplyMemberDto(
    val uname: String = "",
)

@Serializable
data class ReplyContentDto(
    val message: String = "",
)

class BilibiliApiException(
    message: String,
    val code: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

class LoginRequiredException(
    message: String = "登录后才会显示关注更新",
) : Exception(message)

