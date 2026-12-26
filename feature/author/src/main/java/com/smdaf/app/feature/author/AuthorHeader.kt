package com.smdaf.app.feature.author

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.normalizeBilibiliImageUrl
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.theme.fixedControlSp

internal val AUTHOR_TOP_BAR_HEIGHT = 50.dp
private val AVATAR_SIZE = 64.dp
private val AVATAR_RING = 3.dp

@Composable
internal fun AuthorFloatingTopBar(
    profile: AuthorProfile,
    alpha: Float,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().background(colors.surface.copy(alpha = alpha))) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(AUTHOR_TOP_BAR_HEIGHT).padding(horizontal = 10.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            if (alpha < 0.65f) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.36f * (1f - alpha)))
                        .clickable(onClick = onBack),
                    Alignment.Center,
                ) {
                    Icon(SmdafIcons.Back, "返回", Modifier.size(19.dp), Color.White)
                }
            } else {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                    Icon(SmdafIcons.Back, "返回", Modifier.size(20.dp), colors.onSurface)
                }
            }
            if (alpha > 0.1f) {
                Row(
                    Modifier.weight(1f).graphicsLayer { this.alpha = alpha },
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    AuthorAvatar(profile.avatarUrl, 26.dp)
                    Text(
                        profile.name.ifBlank { "个人主页" }, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (alpha > 0.85f) HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.4f * alpha))
    }
}

@Composable
internal fun AuthorProfileHeader(
    profile: AuthorProfile,
    statusBarTop: Dp,
    isSelf: Boolean,
    loading: Boolean,
    isFollowed: Boolean,
    followLoading: Boolean,
    onToggleFollow: () -> Unit,
    onPreviewImage: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val bannerUrl = remember(profile.topBannerUrl, profile.topBannerDarkUrl, isDark) {
        if (isDark) profile.topBannerDarkUrl.ifBlank { profile.topBannerUrl }
        else profile.topBannerUrl.ifBlank { profile.topBannerDarkUrl }
    }
    val bannerH = statusBarTop + if (profile.isCollectionBanner) 158.dp else 136.dp
    val avatarOuter = AVATAR_SIZE + AVATAR_RING * 2
    val fallbackBrush = remember(isDark) {
        Brush.verticalGradient(
            if (isDark) listOf(Color(0xFF232630), Color(0xFF14161C))
            else listOf(Color(0xFFDDE3EE), Color(0xFFECEFF4)),
        )
    }

    Column(Modifier.fillMaxWidth().background(colors.background)) {
        Box(Modifier.fillMaxWidth()) {
            Box(
                Modifier.fillMaxWidth().height(bannerH).background(fallbackBrush)
                    .then(if (bannerUrl.isNotBlank()) Modifier.clickable { onPreviewImage(bannerUrl) } else Modifier),
            ) {
                if (bannerUrl.isNotBlank()) {
                    AuthorFitAsyncImage(
                        url = biliFitThumbnailUrl(normalizeBilibiliImageUrl(bannerUrl), 1280),
                        contentDescription = "主页头图",
                        alignment = if (profile.isCollectionBanner) BiasAlignment(0f, -0.25f) else Alignment.Center,
                        crossfade = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    Modifier.fillMaxWidth().height(statusBarTop + 56.dp)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Transparent))),
                )
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.16f)))),
                )
            }

            Column(
                Modifier.fillMaxWidth().padding(top = bannerH).background(colors.background)
                    .padding(start = 16.dp + avatarOuter + 18.dp, end = 16.dp, top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AuthorStatsBar(profile, loading, Modifier.fillMaxWidth().heightIn(min = if (isSelf) 44.dp else 36.dp))
                if (!isSelf) BiliFollowButton(isFollowed, followLoading, onToggleFollow, Modifier.fillMaxWidth())
            }

            Box(
                Modifier.padding(start = 16.dp, top = bannerH - 22.dp).size(avatarOuter)
                    .clip(CircleShape).background(colors.background).padding(AVATAR_RING)
                    .then(if (profile.avatarUrl.isNotBlank()) Modifier.clickable { onPreviewImage(profile.avatarUrl) } else Modifier),
                Alignment.Center,
            ) { AuthorAvatar(profile.avatarUrl, AVATAR_SIZE) }
        }

        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp)) {
            Text(
                profile.name, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
                color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            AuthorBioAndUidSection(profile.mid, profile.sign, Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun AuthorStatsBar(profile: AuthorProfile, loading: Boolean, modifier: Modifier = Modifier) {
    val stats = remember(profile.followerCount, profile.followingCount, profile.videoCount, loading) {
        buildList {
            profile.followerCount?.let { add(formatViewCount(it) to "粉丝") } ?: if (loading) add("—" to "粉丝") else Unit
            profile.followingCount?.let { add(formatViewCount(it) to "关注") } ?: if (loading) add("—" to "关注") else Unit
            profile.videoCount?.let { add(formatViewCount(it.toLong()) to "视频") }
        }
    }
    if (stats.isEmpty()) {
        Spacer(modifier)
        return
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        stats.forEachIndexed { idx, (value, label) ->
            if (idx > 0) Box(Modifier.width(0.6.dp).height(16.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)))
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
                Text(value, fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
                Text(label, fontSize = 11.5.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun AuthorBioAndUidSection(mid: Long, sign: String, modifier: Modifier = Modifier) {
    val cleanSign = remember(sign) { sign.trim() }
    if (cleanSign.isEmpty() && mid <= 0L) return
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val motion = LocalSmdafDesignTokens.current.motion
    var expanded by remember(mid) { mutableStateOf(false) }

    Column(modifier.fillMaxWidth().animateContentSize(motion.spatialSpring(IntSize.VisibilityThreshold))) {
        if (!expanded) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { expanded = true }, verticalAlignment = Alignment.Bottom) {
                if (cleanSign.isNotEmpty()) {
                    Text(cleanSign, Modifier.weight(1f), color = colors.onSurfaceVariant, fontSize = 12.5.sp, lineHeight = 17.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("展开", Modifier.padding(start = 8.dp), color = colors.primary, fontSize = 12.5.sp, lineHeight = 17.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                } else {
                    Text("展开", color = colors.onSurfaceVariant.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                }
            }
        } else {
            if (cleanSign.isNotEmpty()) {
                Text(cleanSign, Modifier.fillMaxWidth(), color = colors.onSurfaceVariant, fontSize = 12.5.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(7.dp))
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (mid > 0L) {
                    Row(
                        Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("UID", "$mid"))
                            Toast.makeText(context, "已复制 UID $mid", Toast.LENGTH_SHORT).show()
                        }.padding(2.dp),
                        Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = Color.Transparent, shape = RoundedCornerShape(3.5.dp),
                            border = BorderStroke(0.75.dp, colors.onSurfaceVariant.copy(alpha = 0.55f)),
                        ) {
                            Text("UID", Modifier.padding(horizontal = 3.5.dp, vertical = 1.dp), color = colors.onSurfaceVariant, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Medium)
                        }
                        Text("$mid", fontSize = 12.sp, color = colors.onSurfaceVariant)
                        Icon(SmdafIcons.Copy, "复制 UID", Modifier.size(12.dp), colors.onSurfaceVariant.copy(alpha = 0.72f))
                    }
                } else Spacer(Modifier.width(1.dp))
                Text(
                    "收起",
                    Modifier.clip(RoundedCornerShape(6.dp)).clickable { expanded = false }.padding(horizontal = 4.dp, vertical = 2.dp),
                    color = colors.primary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun BiliFollowButton(
    isFollowed: Boolean,
    followLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(isFollowed) {
        if (!initialized) {
            initialized = true
            return@LaunchedEffect
        }
        scale.animateTo(0.95f, tween(70))
        scale.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
    }
    val bg by animateColorAsState(
        if (isFollowed) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary, tween(180), label = "f-bg",
    )
    val fg by animateColorAsState(
        if (isFollowed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary, tween(180), label = "f-fg",
    )

    Surface(
        color = bg, contentColor = fg, shape = RoundedCornerShape(8.dp),
        modifier = modifier.height(34.dp).graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(RoundedCornerShape(8.dp)).clickable(enabled = !followLoading, onClick = onClick),
    ) {
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            if (followLoading) {
                CircularProgressIndicator(Modifier.size(14.dp), fg, 2.dp)
            } else {
                AnimatedVisibility(isFollowed, enter = fadeIn(tween(150)) + scaleIn(tween(160), initialScale = 0.6f), exit = fadeOut(tween(100))) {
                    Icon(SmdafIcons.Check, null, Modifier.size(14.dp), fg)
                }
                Text(
                    if (isFollowed) "已关注" else "+ 关注",
                    fontSize = fixedControlSp(13.5f), lineHeight = fixedControlSp(16.5f),
                    fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, softWrap = false,
                )
            }
        }
    }
}
