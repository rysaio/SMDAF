package com.smdaf.app.feature.search

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import com.smdaf.app.ui.components.LocalIsTopRoute
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafFlatCard
import com.smdaf.app.ui.designsystem.SmdafIcons
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun SearchScreen(
    onBack: () -> Unit,
    viewModel: SearchViewModel,
    contentPadding: PaddingValues,
    onOpenSearchResults: (String) -> Unit = {},
    onOpenRecommendLab: () -> Unit = {},
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.observeAsState(emptyList())
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var historyExpanded by rememberSaveable { mutableStateOf(false) }
    var blankInputHint by remember { mutableStateOf(false) }

    // 仅响应显式聚焦触发，进入发现页默认不弹输入法
    LaunchedEffect(state.focusTrigger) {
        if (state.focusTrigger > 0) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val navigateWithQuery = { rawQuery: String ->
        val trimmed = rawQuery.trim()
        if (trimmed.isBlank()) {
            blankInputHint = true
            viewModel.search()
        } else {
            blankInputHint = false
            focusManager.clearFocus()
            keyboardController?.hide()
            val bvid = videoBvid(trimmed)
            val mid = authorMid(trimmed)
            when {
                bvid != null -> {
                    viewModel.recordDirectSearch(trimmed)
                    onOpenVideo(bvid, "")
                }
                mid != null -> {
                    viewModel.recordDirectSearch(trimmed)
                    onOpenAuthor(mid, "", "")
                }
                else -> {
                    viewModel.onQueryChange(trimmed)
                    onOpenSearchResults(trimmed)
                }
            }
        }
    }

    val tokens = LocalSmdafDesignTokens.current
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .swipeLeftToReturn(onBack)
            .verticalScroll(scrollState)
            .padding(
                start = tokens.spacing.pageHorizontal + 2.dp,
                end = tokens.spacing.pageHorizontal + 2.dp,
                top = 8.dp,
                bottom = contentPadding.calculateBottomPadding() + 18.dp,
            ),
    ) {
        Text(
            text = "发现",
            fontSize = 22.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactSearchBar(
                value = state.query,
                onValueChange = {
                    blankInputHint = false
                    viewModel.onQueryChange(it)
                },
                placeholder = "搜索视频、UP 主或 BV 号",
                onClear = {
                    blankInputHint = false
                    viewModel.clearQuery()
                },
                onSubmit = { navigateWithQuery(state.query) },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .height(38.dp)
                    .clip(CircleShape)
                    .clickable { navigateWithQuery(state.query) },
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 15.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "搜索",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = blankInputHint && state.query.isBlank(),
            enter = fadeIn(tween(tokens.motion.quickFadeMillis)) + expandVertically(),
            exit = fadeOut(tween(tokens.motion.quickFadeMillis)) + shrinkVertically(),
        ) {
            Text(
                text = "请输入搜索关键词",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 12.dp, top = 6.dp),
            )
        }

        Spacer(Modifier.height(12.dp))

        if (searchHistory.isNotEmpty()) {
            SearchHistoryDrawerCard(
                history = searchHistory,
                expanded = historyExpanded,
                onToggleExpand = { historyExpanded = !historyExpanded },
                onSelectHistory = navigateWithQuery,
                onRemoveHistory = viewModel::removeSearchHistory,
                onClearHistory = viewModel::clearSearchHistory,
            )
            Spacer(Modifier.height(12.dp))
        }

        if (SHOW_RECOMMEND_LAB) {
            DiscoverRecommendLabCard(onClick = onOpenRecommendLab)
        }
    }
}

private const val SHOW_RECOMMEND_LAB = false

@Composable
private fun DiscoverRecommendLabCard(onClick: () -> Unit) {
    SmdafFlatCard(
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.Sparkles,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "画像推送测试",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "种子视频 · 主题权重 · 喜好主播",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = SmdafIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun CompactSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = CircleShape
    val textColor = MaterialTheme.colorScheme.onSurface
    val hintColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = 0.75.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                shape = shape,
            )
            .padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = SmdafIcons.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    color = hintColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = textColor,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            IconButton(
                onClick = onClear,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = SmdafIcons.Close,
                    contentDescription = "清空输入",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHistoryDrawerCard(
    history: List<String>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onSelectHistory: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    val motion = LocalSmdafDesignTokens.current.motion
    val shownHistory = SearchViewModel.visibleHistory(history, expanded)
    val hasHiddenHistory = history.size > SearchViewModel.DEFAULT_VISIBLE_HISTORY_COUNT

    SmdafFlatCard(
        modifier = Modifier.animateContentSize(
            animationSpec = motion.quickSpatialSpring(),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = SmdafIcons.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "搜索历史",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (history.isNotEmpty()) {
                    TextButton(
                        onClick = onClearHistory,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(
                            text = "清空",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (shownHistory.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    shownHistory.forEach { term ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.74f),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onSelectHistory(term) }
                                    .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = term,
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Icon(
                                    imageVector = SmdafIcons.Close,
                                    contentDescription = "删除历史词 $term",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .clickable { onRemoveHistory(term) },
                                )
                            }
                        }
                    }
                }

                if (hasHiddenHistory) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = onToggleExpand,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .height(28.dp),
                    ) {
                        val hiddenCount = history.size - SearchViewModel.DEFAULT_VISIBLE_HISTORY_COUNT
                        Text(
                            text = if (expanded) "收起部分历史" else "展开更多 ($hiddenCount)",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private val bvidPattern = Regex("BV[0-9A-Za-z]{10}")
private val uidInputPattern = Regex("^(?:uid|mid):\\s*(\\d+)$", RegexOption.IGNORE_CASE)

internal fun videoBvid(input: String): String? {
    val query = input.trim()
    if (bvidPattern.matches(query)) return query
    val url = query.toHttpUrlOrNull() ?: return null
    if (url.host !in setOf("www.bilibili.com", "m.bilibili.com", "bilibili.com")) return null
    if (url.pathSegments.firstOrNull() != "video") return null
    return url.pathSegments.getOrNull(1)?.takeIf(bvidPattern::matches)
}

internal fun authorMid(input: String): Long? {
    val query = input.trim()
    uidInputPattern.matchEntire(query)?.let { match ->
        return match.groupValues[1].toLongOrNull()?.takeIf { it > 0L }
    }
    val url = query.toHttpUrlOrNull() ?: return null
    if (url.host !in setOf("space.bilibili.com", "m.bilibili.com")) return null
    return if (url.host == "space.bilibili.com") {
        url.pathSegments.firstOrNull()?.toLongOrNull()?.takeIf { it > 0L }
    } else if (url.pathSegments.firstOrNull() == "space") {
        url.pathSegments.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }
    } else {
        null
    }
}


@Composable
private fun Modifier.swipeLeftToReturn(onBack: () -> Unit): Modifier {
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    var distance by remember { mutableFloatStateOf(0f) }
    return draggable(
        orientation = Orientation.Horizontal,
        state = rememberDraggableState { distance += it },
        enabled = LocalIsTopRoute.current,
        onDragStarted = { distance = 0f },
        onDragStopped = { if (distance <= -threshold) onBack() },
    )
}
