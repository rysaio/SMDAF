package com.smdaf.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.theme.FavoriteRemoveRedDark
import com.smdaf.app.ui.theme.FavoriteRemoveRedLight
import com.smdaf.app.ui.theme.FollowPillContainerDark
import com.smdaf.app.ui.theme.FollowPillContainerLight
import com.smdaf.app.ui.theme.FollowPillContentDark
import com.smdaf.app.ui.theme.FollowPillContentLight
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.VideoDetailDividerDark
import com.smdaf.app.ui.theme.VideoDetailDividerLight
import com.smdaf.app.ui.theme.VideoDetailPageCardDark
import com.smdaf.app.ui.theme.VideoDetailPageCardLight
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryDark
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryLight
import com.smdaf.app.ui.theme.VideoDetailTextSecondaryDark
import com.smdaf.app.ui.theme.VideoDetailTextSecondaryLight
import com.smdaf.app.ui.theme.fixedControlSp

@Composable
fun FavoriteCategorySheet(
    currentCategory: String,
    categories: List<String>,
    onSelectCategory: (String) -> Unit,
    onCreateCategory: (String) -> Unit,
    onRemoveFavorite: () -> Unit,
    onDismiss: () -> Unit,
    bilibiliFolders: List<BilibiliFavoriteFolder> = emptyList(),
    foldersLoading: Boolean = false,
    onToggleBilibiliFolder: ((BilibiliFavoriteFolder) -> Unit)? = null,
    showRemoveFavorite: Boolean = true,
    remoteOnly: Boolean = false,
    foldersError: String? = null,
    foldersErrorActionLabel: String? = null,
    onFoldersErrorAction: (() -> Unit)? = null,
) {
    var newCategory by remember { mutableStateOf("") }
    var creatingNew by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val useRemoteFolders = remoteOnly || (onToggleBilibiliFolder != null && (foldersLoading || bilibiliFolders.isNotEmpty()))
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val cardBg = if (isDark) VideoDetailPageCardDark else VideoDetailPageCardLight
    val primaryText = if (isDark) VideoDetailTextPrimaryDark else VideoDetailTextPrimaryLight
    val secondaryText = if (isDark) VideoDetailTextSecondaryDark else VideoDetailTextSecondaryLight
    val dividerColor = if (isDark) VideoDetailDividerDark else VideoDetailDividerLight
    val removeFavoriteColor = if (isDark) FavoriteRemoveRedDark else FavoriteRemoveRedLight
    val accentColor = MaterialTheme.colorScheme.primary

    LaunchedEffect(creatingNew) {
        if (creatingNew) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val submitNewCategory = {
        val trimmed = newCategory.trim()
        if (trimmed.isNotEmpty()) {
            onCreateCategory(trimmed)
            onDismiss()
        }
    }

    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            // 顶栏：左侧主标题 + 右侧轻量取消收藏入口
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 12.dp, top = 2.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (useRemoteFolders) "保存到收藏夹" else "选择收藏分类",
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                )
                if (showRemoveFavorite) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                onRemoveFavorite()
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "取消收藏",
                            fontSize = fixedControlSp(13f),
                            lineHeight = fixedControlSp(16f),
                            fontWeight = FontWeight.Medium,
                            color = removeFavoriteColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (useRemoteFolders) {
                    if (foldersLoading && bilibiliFolders.isEmpty()) {
                        repeat(3) {
                            FavoriteFolderSkeletonRow()
                        }
                    } else if (!foldersError.isNullOrBlank() && bilibiliFolders.isEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = foldersError,
                                fontSize = 13.5.sp,
                                color = secondaryText,
                                modifier = Modifier.weight(1f),
                            )
                            if (!foldersErrorActionLabel.isNullOrBlank() && onFoldersErrorAction != null) {
                                Spacer(Modifier.width(12.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(cardBg)
                                        .clickable(onClick = onFoldersErrorAction)
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                                ) {
                                    Text(
                                        text = foldersErrorActionLabel,
                                        fontSize = fixedControlSp(13f),
                                        fontWeight = FontWeight.Medium,
                                        color = primaryText,
                                    )
                                }
                            }
                        }
                    } else {
                        bilibiliFolders.forEach { folder ->
                            FavoriteFolderRow(
                                title = folder.title,
                                countText = if (folder.mediaCount > 0) "${folder.mediaCount}" else null,
                                badgeText = if (folder.isDefault) "默认" else null,
                                selected = folder.isFavorited,
                                multiSelect = true,
                                isDark = isDark,
                                primaryText = primaryText,
                                secondaryText = secondaryText,
                                accentColor = accentColor,
                                chipBg = cardBg,
                                onClick = { onToggleBilibiliFolder?.invoke(folder) },
                            )
                        }
                    }
                } else {
                    FavoriteFolderRow(
                        title = "默认收藏",
                        countText = null,
                        badgeText = null,
                        selected = currentCategory.isBlank(),
                        multiSelect = false,
                        isDark = isDark,
                        primaryText = primaryText,
                        secondaryText = secondaryText,
                        accentColor = accentColor,
                        chipBg = cardBg,
                        onClick = {
                            onSelectCategory("")
                            onDismiss()
                        },
                    )
                    categories.forEach { cat ->
                        FavoriteFolderRow(
                            title = cat,
                            countText = null,
                            badgeText = null,
                            selected = currentCategory == cat,
                            multiSelect = false,
                            isDark = isDark,
                            primaryText = primaryText,
                            secondaryText = secondaryText,
                            accentColor = accentColor,
                            chipBg = cardBg,
                            onClick = {
                                onSelectCategory(cat)
                                onDismiss()
                            },
                        )
                    }
                }

                val showCreateEntry = !useRemoteFolders ||
                    (foldersError.isNullOrBlank() && (!foldersLoading || bilibiliFolders.isNotEmpty()))
                if (showCreateEntry) {
                    Spacer(Modifier.height(6.dp))

                    // 默认收起的「+ 新建收藏夹/分类」触发条，点按后柔和展开紧凑输入框
                    if (!creatingNew) {
                    Surface(
                        color = cardBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { creatingNew = true },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = SmdafIcons.Plus.withStrokeWidth(2.1f),
                                contentDescription = null,
                                tint = primaryText,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (useRemoteFolders) "新建收藏夹" else "新建收藏分类",
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.Medium,
                                color = primaryText,
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = creatingNew,
                    enter = expandVertically(tween(180, easing = FastOutSlowInEasing)) + fadeIn(tween(150)),
                    exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(120)),
                ) {
                    val canSubmit = newCategory.trim().isNotEmpty()
                    val createBg = when {
                        !canSubmit -> cardBg
                        isDark -> FollowPillContainerDark
                        else -> FollowPillContainerLight
                    }
                    val createContent = when {
                        !canSubmit -> secondaryText.copy(alpha = 0.6f)
                        isDark -> FollowPillContentDark
                        else -> FollowPillContentLight
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(cardBg)
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (newCategory.isEmpty()) {
                                Text(
                                    text = if (useRemoteFolders) "输入收藏夹名称" else "输入分类名称",
                                    fontSize = 13.5.sp,
                                    color = secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = newCategory,
                                onValueChange = { newCategory = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = primaryText,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                ),
                                cursorBrush = SolidColor(accentColor),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submitNewCategory() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester),
                            )
                        }

                        Surface(
                            onClick = submitNewCategory,
                            enabled = canSubmit,
                            shape = CircleShape,
                            color = createBg,
                            contentColor = createContent,
                            modifier = Modifier
                                .height(36.dp)
                                .defaultMinSize(minWidth = 58.dp),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "创建",
                                    fontSize = fixedControlSp(13f),
                                    lineHeight = fixedControlSp(16f),
                                    fontWeight = FontWeight.SemiBold,
                                    color = createContent,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable {
                                    newCategory = ""
                                    creatingNew = false
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = SmdafIcons.Close.withStrokeWidth(2.0f),
                                contentDescription = "取消新建",
                                tint = secondaryText,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun FavoriteFolderRow(
    title: String,
    countText: String?,
    badgeText: String?,
    selected: Boolean,
    multiSelect: Boolean,
    isDark: Boolean,
    primaryText: Color,
    secondaryText: Color,
    accentColor: Color,
    chipBg: Color,
    onClick: () -> Unit,
) {
    val rowBg by animateColorAsState(
        targetValue = if (selected) {
            accentColor.copy(alpha = if (isDark) 0.12f else 0.07f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(160),
        label = "fav-row-bg",
    )
    val boxShape = if (multiSelect) RoundedCornerShape(6.dp) else CircleShape
    val checkBg by animateColorAsState(
        targetValue = if (selected) accentColor else Color.Transparent,
        animationSpec = tween(160),
        label = "fav-check-bg",
    )
    val checkBorder by animateColorAsState(
        targetValue = if (selected) accentColor else secondaryText.copy(alpha = 0.55f),
        animationSpec = tween(160),
        label = "fav-check-border",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(rowBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(boxShape)
                .background(checkBg)
                .border(BorderStroke(1.6.dp, checkBorder), boxShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = SmdafIcons.Check.withStrokeWidth(2.6f),
                    contentDescription = "已选中",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
            }
        }

        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                fontSize = 14.5.sp,
                lineHeight = 19.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) primaryText else primaryText.copy(alpha = 0.90f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!badgeText.isNullOrBlank()) {
                Surface(
                    color = chipBg,
                    shape = RoundedCornerShape(5.dp),
                ) {
                    Text(
                        text = badgeText,
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = secondaryText,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
        }

        if (!countText.isNullOrBlank()) {
            Text(
                text = "$countText 个视频",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = secondaryText,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun FavoriteFolderSkeletonRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SmdafShimmerBox(shape = RoundedCornerShape(6.dp), modifier = Modifier.size(20.dp))
        SmdafShimmerBox(shape = RoundedCornerShape(4.dp), modifier = Modifier.weight(1f).height(15.dp))
        SmdafShimmerBox(shape = RoundedCornerShape(4.dp), modifier = Modifier.width(42.dp).height(12.dp))
    }
}
