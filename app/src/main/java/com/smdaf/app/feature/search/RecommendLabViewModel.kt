package com.smdaf.app.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.recommend.ProfileTestResult
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.TopicBoostRule
import com.smdaf.app.domain.UserPreferenceConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RecommendLabUiState(
    val seedInput: String = "",
    val config: UserPreferenceConfig = UserPreferenceConfig(),
    val recentLibraryVideos: List<LibraryVideo> = emptyList(),
    val testing: Boolean = false,
    val testResult: ProfileTestResult? = null,
    val testError: String? = null,
)

class RecommendLabViewModel(
    private val configFlow: Flow<UserPreferenceConfig> = emptyFlow(),
    private val historyFlow: Flow<List<LibraryVideo>> = emptyFlow(),
    private val favoritesFlow: Flow<List<LibraryVideo>> = emptyFlow(),
    private val addSeedsAction: suspend (List<String>) -> Unit = {},
    private val removeSeedAction: suspend (String) -> Unit = {},
    private val clearSeedsAction: suspend () -> Unit = {},
    private val toggleFavoriteCreatorAction: suspend (Long, String) -> Unit = { _, _ -> },
    private val updateRatiosAction: suspend (Float, Float) -> Unit = { _, _ -> },
    private val setFilterShortsAction: suspend (Boolean, Int) -> Unit = { _, _ -> },
    private val toggleTopicRuleAction: suspend (String) -> Unit = {},
    private val upsertTopicRuleAction: suspend (TopicBoostRule) -> Unit = {},
    private val runProfileTestAction: suspend (List<String>, UserPreferenceConfig) -> ProfileTestResult,
) : ViewModel() {
    constructor(container: AppContainer) : this(
        configFlow = container.recommendPrefs.config,
        historyFlow = container.library.history,
        favoritesFlow = container.library.favorites,
        addSeedsAction = container.recommendPrefs::addSeedBvids,
        removeSeedAction = container.recommendPrefs::removeSeedBvid,
        clearSeedsAction = container.recommendPrefs::clearSeedBvids,
        toggleFavoriteCreatorAction = container.recommendPrefs::toggleFavoriteCreator,
        updateRatiosAction = container.recommendPrefs::updateRatios,
        setFilterShortsAction = container.recommendPrefs::setFilterShortsAndClips,
        toggleTopicRuleAction = container.recommendPrefs::toggleTopicRule,
        upsertTopicRuleAction = container.recommendPrefs::upsertTopicRule,
        runProfileTestAction = container.recommendations::runProfileTest,
    )

    private val mutableState = MutableStateFlow(RecommendLabUiState())
    val state: StateFlow<RecommendLabUiState> = mutableState.asStateFlow()
    private var testJob: Job? = null
    private var latestHistory: List<LibraryVideo> = emptyList()
    private var latestFavorites: List<LibraryVideo> = emptyList()

    init {
        viewModelScope.launch {
            configFlow.collect { cfg ->
                mutableState.update { it.copy(config = cfg) }
            }
        }
        viewModelScope.launch {
            historyFlow.collect { list ->
                latestHistory = list
                mergeRecentLibrary()
            }
        }
        viewModelScope.launch {
            favoritesFlow.collect { list ->
                latestFavorites = list
                mergeRecentLibrary()
            }
        }
    }

    private fun mergeRecentLibrary() {
        val merged = (latestFavorites + latestHistory).distinctBy { it.bvid }.take(12)
        mutableState.update { it.copy(recentLibraryVideos = merged) }
    }

    fun onSeedInputChange(value: String) {
        mutableState.update { it.copy(seedInput = value, testError = null) }
    }

    fun addSeedsFromInput() {
        val extracted = extractSeedBvids(mutableState.value.seedInput)
        if (extracted.isEmpty()) {
            mutableState.update { it.copy(testError = "未识别到 BV 号或 B 站视频链接") }
            return
        }
        mutableState.update { it.copy(seedInput = "", testError = null) }
        viewModelScope.launch { addSeedsAction(extracted) }
    }

    fun importRecentFromLibrary() {
        val bvids = mutableState.value.recentLibraryVideos.take(5).map { it.bvid }
        if (bvids.isEmpty()) {
            mutableState.update { it.copy(testError = "暂无历史或收藏视频可导入") }
            return
        }
        mutableState.update { it.copy(testError = null) }
        viewModelScope.launch { addSeedsAction(bvids) }
    }

    fun removeSeed(bvid: String) {
        viewModelScope.launch { removeSeedAction(bvid) }
    }

    fun clearSeeds() {
        viewModelScope.launch { clearSeedsAction() }
    }

    fun toggleFavoriteCreator(mid: Long, name: String) {
        viewModelScope.launch { toggleFavoriteCreatorAction(mid, name) }
    }

    fun updateRatios(preferredRatio: Float, officialRatio: Float) {
        viewModelScope.launch { updateRatiosAction(preferredRatio, officialRatio) }
    }

    fun setFilterShorts(enabled: Boolean) {
        viewModelScope.launch { setFilterShortsAction(enabled, mutableState.value.config.minDurationSeconds) }
    }

    fun toggleTopicRule(ruleId: String) {
        viewModelScope.launch { toggleTopicRuleAction(ruleId) }
    }

    fun addCustomTopicRule(name: String, keywordsText: String, officialKeywordsText: String) {
        val cleanName = name.trim()
        val keywords = keywordsText.split(',', '，', ' ').map { it.trim() }.filter { it.isNotBlank() }
        if (cleanName.isBlank() || keywords.isEmpty()) return
        val official = officialKeywordsText.split(',', '，', ' ').map { it.trim() }.filter { it.isNotBlank() }
        val rule = TopicBoostRule(
            id = "custom_${cleanName.hashCode()}",
            name = cleanName,
            keywords = keywords,
            officialKeywords = official,
            preferredCreatorRatio = 0.40f,
            officialRatio = 0.25f,
            enabled = true,
        )
        viewModelScope.launch { upsertTopicRuleAction(rule) }
    }

    fun runTest() {
        val current = mutableState.value
        val seeds = current.config.seedBvids.ifEmpty {
            extractSeedBvids(current.seedInput)
        }
        if (seeds.isEmpty()) {
            mutableState.update { it.copy(testError = "请先添加至少一个种子视频") }
            return
        }
        testJob?.cancel()
        testJob = viewModelScope.launch {
            mutableState.update { it.copy(testing = true, testError = null) }
            try {
                val result = runProfileTestAction(seeds, current.config)
                mutableState.update { it.copy(testing = false, testResult = result, testError = null) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(testing = false, testError = error.message ?: "推送测试执行失败")
                }
            }
        }
    }

    fun buildTestMixPlaylist(startBvid: String? = null): PlaybackPlaylist? {
        val result = mutableState.value.testResult ?: return null
        val recItems = result.batch.items.map { rec ->
            PlaylistItem(
                bvid = rec.candidate.bvid,
                title = rec.candidate.title,
                creatorName = rec.candidate.creatorName,
                creatorId = rec.candidate.creatorId,
                coverUrl = rec.candidate.coverUrl,
                durationText = rec.candidate.durationText,
                publishedAtEpochSeconds = rec.candidate.publishedAtEpochSeconds,
            )
        }
        if (recItems.isEmpty()) return null
        val startIndex = startBvid?.let { bvid ->
            recItems.indexOfFirst { it.bvid == bvid }.takeIf { it >= 0 }
        } ?: 0
        return PlaybackPlaylist(
            id = "profile-lab-mix",
            title = "画像测试合集",
            subtitle = result.batch.matchedTopics.joinToString(" · "),
            sourceType = PlaylistSourceType.RECOMMENDED_MIX,
            items = recItems,
            currentIndex = startIndex,
        )
    }

    companion object {
        private val BVID_FIND_REGEX = Regex("BV[0-9A-Za-z]{10}")

        fun extractSeedBvids(rawInput: String): List<String> =
            BVID_FIND_REGEX.findAll(rawInput)
                .map { it.value }
                .distinct()
                .toList()
    }
}
