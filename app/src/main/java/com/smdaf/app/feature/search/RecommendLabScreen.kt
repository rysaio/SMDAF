package com.smdaf.app.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.RecommendedVideo
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.SmdafFlatCard
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafSquircleShape
import com.smdaf.app.ui.formatViewCount
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun RecommendLabScreen(
    viewModel: RecommendLabViewModel,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val config = state.config
    val result = state.testResult

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("推送测试", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = SmdafIcons.Back, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "lab-seeds") {
                SmdafFlatCard(shape = SmdafSquircleShape(16.dp), cornerRadius = 16.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "测试种子视频 (${config.seedBvids.size})",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = viewModel::importRecentFromLibrary,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text("导入近期", fontSize = 12.sp)
                            }
                            if (config.seedBvids.isNotEmpty()) {
                                TextButton(
                                    onClick = viewModel::clearSeeds,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text("清空", fontSize = 12.sp)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompactSearchBar(
                                value = state.seedInput,
                                onValueChange = viewModel::onSeedInputChange,
                                placeholder = "粘贴 BV 号或视频链接",
                                onClear = { viewModel.onSeedInputChange("") },
                                onSubmit = viewModel::addSeedsFromInput,
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .height(38.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = viewModel::addSeedsFromInput),
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "添加",
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }

                        if (config.seedBvids.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                config.seedBvids.forEach { bvid ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                                        shape = CircleShape,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(text = bvid, fontSize = 12.sp)
                                            Icon(
                                                imageVector = SmdafIcons.Close,
                                                contentDescription = "移除 $bvid",
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clip(CircleShape)
                                                    .clickable { viewModel.removeSeed(bvid) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "lab-weights") {
                SmdafFlatCard(shape = SmdafSquircleShape(16.dp), cornerRadius = 16.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "过滤低质短视频与切片",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = config.filterShortsAndClips,
                                onCheckedChange = viewModel::setFilterShorts,
                            )
                        }

                        Text(
                            text = "喜好主播权重 ${(config.preferredCreatorRatio * 100).roundToInt()}%",
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Slider(
                            value = config.preferredCreatorRatio,
                            onValueChange = { viewModel.updateRatios(it, config.officialAccountRatio) },
                            valueRange = 0f..0.7f,
                        )

                        Text(
                            text = "官方账号权重 ${(config.officialAccountRatio * 100).roundToInt()}%",
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Slider(
                            value = config.officialAccountRatio,
                            onValueChange = { viewModel.updateRatios(config.preferredCreatorRatio, it) },
                            valueRange = 0f..0.6f,
                        )

                        Text(
                            text = "主题定向加权",
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            config.topicRules.forEach { rule ->
                                FilterChip(
                                    selected = rule.enabled,
                                    onClick = { viewModel.toggleTopicRule(rule.id) },
                                    label = { Text(rule.name, fontSize = 12.sp) },
                                )
                            }
                        }

                        if (config.favoriteCreatorMids.isNotEmpty()) {
                            Text(
                                text = "喜好主播 (${config.favoriteCreatorMids.size})",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                config.favoriteCreatorMids.forEach { mid ->
                                    val name = config.favoriteCreatorNames[mid] ?: "UID $mid"
                                    FilterChip(
                                        selected = true,
                                        onClick = { viewModel.toggleFavoriteCreator(mid, name) },
                                        label = { Text(name, fontSize = 12.sp) },
                                        trailingIcon = {
                                            Icon(
                                                imageVector = SmdafIcons.Close,
                                                contentDescription = null,
                                                modifier = Modifier.size(13.dp),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "lab-run") {
                Button(
                    onClick = viewModel::runTest,
                    enabled = !state.testing,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                ) {
                    if (state.testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在计算推荐…")
                    } else {
                        Icon(
                            imageVector = SmdafIcons.Sparkles,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("运行画像推送测试")
                    }
                }
            }

            if (state.testError != null) {
                item(key = "lab-error") {
                    MessagePanel(
                        title = "推送测试未完成",
                        detail = state.testError.orEmpty(),
                    )
                }
            }

            if (result != null) {
                item(key = "lab-result-header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "测试结果 (${result.batch.items.size})",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val diag = buildString {
                                if (result.batch.matchedTopics.isNotEmpty()) {
                                    append(result.batch.matchedTopics.joinToString(" · "))
                                }
                                if (result.batch.filteredOutCount > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append("过滤 ${result.batch.filteredOutCount} 条低质")
                                }
                            }
                            if (diag.isNotEmpty()) {
                                Text(
                                    text = diag,
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (result.batch.items.isNotEmpty()) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        val mix = viewModel.buildTestMixPlaylist()
                                        if (mix != null && onOpenPlaylist != null) {
                                            onOpenPlaylist(mix, 0)
                                        }
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = SmdafIcons.ListVideo,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = "合集连播",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }

                items(
                    items = result.batch.items,
                    key = { "lab-rec-${it.candidate.bvid}" },
                ) { item ->
                    val isFavCreator = item.candidate.creatorId in config.favoriteCreatorMids
                    LabResultRow(
                        item = item,
                        isFavoriteCreator = isFavCreator,
                        onToggleFavoriteCreator = {
                            viewModel.toggleFavoriteCreator(item.candidate.creatorId, item.candidate.creatorName)
                        },
                        onClick = {
                            val mix = viewModel.buildTestMixPlaylist(item.candidate.bvid)
                            if (mix != null && onOpenPlaylist != null) {
                                onOpenPlaylist(mix, mix.currentIndex)
                            } else {
                                onOpenVideo(item.candidate.bvid, item.candidate.coverUrl)
                            }
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabResultRow(
    item: RecommendedVideo,
    isFavoriteCreator: Boolean,
    onToggleFavoriteCreator: () -> Unit,
    onClick: () -> Unit,
) {
    val video = item.candidate
    SmdafFlatCard(
        shape = SmdafSquircleShape(14.dp),
        cornerRadius = 14.dp,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                SizedAsyncImage(
                    url = video.coverUrl,
                    widthDp = 120.dp,
                    heightDp = 68.dp,
                    modifier = Modifier.fillMaxSize(),
                )
                VideoDurationBadge(
                    text = video.durationText,
                    compact = true,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                val meta = buildString {
                    if (video.creatorName.isNotBlank()) append(video.creatorName)
                    if (video.stat.view > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append("${formatViewCount(video.stat.view)}播放")
                    }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.badges.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        item.badges.forEach { badge ->
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f),
                            ) {
                                Text(
                                    text = badge,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (video.creatorId > 0L) {
                IconButton(
                    onClick = onToggleFavoriteCreator,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = SmdafIcons.Star,
                        contentDescription = if (isFavoriteCreator) "取消喜好主播" else "设为喜好主播",
                        tint = if (isFavoriteCreator) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
