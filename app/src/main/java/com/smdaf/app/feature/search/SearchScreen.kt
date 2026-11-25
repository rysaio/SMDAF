package com.smdaf.app.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SearchCreatorRow
import com.smdaf.app.ui.components.SearchVideoRow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    contentPadding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    LaunchedEffect(state.focusTrigger) {
        if (!state.hasSearched) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val submitDirectOrSearch = { rawQuery: String ->
        val bvid = videoBvid(rawQuery)
        val mid = authorMid(rawQuery)
        when {
            bvid != null -> {
                viewModel.recordDirectSearch(rawQuery)
                onOpenVideo(bvid, "")
            }
            mid != null -> {
                viewModel.recordDirectSearch(rawQuery)
                onOpenAuthor(mid, "", "")
            }
            else -> viewModel.search()
        }
    }
    val submit = {
        focusManager.clearFocus()
        keyboardController?.hide()
        submitDirectOrSearch(state.query)
    }

    val onSelectHistory = { query: String ->
        focusManager.clearFocus()
        keyboardController?.hide()
        val bvid = videoBvid(query)
        val mid = authorMid(query)
        when {
            bvid != null -> {
                viewModel.recordDirectSearch(query)
                onOpenVideo(bvid, "")
            }
            mid != null -> {
                viewModel.recordDirectSearch(query)
                onOpenAuthor(mid, "", "")
            }
            else -> viewModel.searchFromHistory(query)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (state.query.isNotEmpty()) {
                    {
                        IconButton(onClick = viewModel::clearQuery) {
                            Icon(Icons.Default.Close, contentDescription = "清空输入")
                        }
                    }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                shape = RoundedCornerShape(24.dp),
            )
            Button(
                onClick = submit,
                enabled = !state.loading,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.height(50.dp),
            ) {
                Text("搜索")
            }
        }

        when {
            state.error != null -> MessagePanel(
                title = "搜索没有完成",
                detail = state.error.orEmpty(),
                actionLabel = if (state.query.isNotBlank()) "再试一次" else null,
                onAction = if (state.query.isNotBlank()) submit else null,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            )
            state.loading -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 44.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
            }
            !state.hasSearched -> SearchIdleContent(
                history = state.searchHistory,
                onSelectHistory = onSelectHistory,
                onRemoveHistory = viewModel::removeSearchHistory,
                onClearHistory = viewModel::clearSearchHistory,
            )
            state.results.isEmpty() && state.creatorResults.isEmpty() -> EmptyCanvas(
                title = "没有找到相关内容",
                detail = "换一个关键词再试",
            )
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val topCreators = state.creatorResults.take(3)
                if (topCreators.isNotEmpty()) {
                    items(
                        items = topCreators,
                        key = { "creator-${it.mid}" },
                        contentType = { "creator-row" },
                    ) { creator ->
                        SearchCreatorRow(
                            creator = creator,
                            onClick = {
                                onOpenAuthor(creator.mid, creator.name, creator.avatarUrl)
                            },
                        )
                    }
                    if (state.results.isNotEmpty()) {
                        item(key = "creators-videos-divider", contentType = "divider") {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                modifier = Modifier.padding(vertical = 6.dp),
                            )
                        }
                    }
                }
                items(
                    items = state.results,
                    key = { "video-${it.bvid}" },
                    contentType = { "video-row" },
                ) { video ->
                    SearchVideoRow(
                        video = video,
                        onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                        onCreatorClick = if (video.creatorId > 0L) {
                            { onOpenAuthor(video.creatorId, video.creatorName, "") }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchIdleContent(
    history: List<String>,
    onSelectHistory: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    if (history.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize())
        return
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "搜索历史",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = onClearHistory) {
                Text("清空")
            }
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            history.forEach { term ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { onSelectHistory(term) }
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = term,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "删除历史词 $term",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(16.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onRemoveHistory(term) },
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
