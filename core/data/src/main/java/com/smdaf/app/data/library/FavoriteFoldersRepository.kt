package com.smdaf.app.data.library

import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.BilibiliIdCodec
import com.smdaf.app.domain.FavoriteFolderSortOrder
import com.smdaf.app.domain.FavoriteResourcesPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 收藏夹唯一身份键，区分自建收藏夹、收藏的他人收藏夹与收藏的合集，避免跨类型 ID 冲突。 */
fun favoriteFolderStableKey(folder: BilibiliFavoriteFolder): String =
    favoriteFolderStableKey(isCollected = folder.isCollected, isSeason = folder.isSeason, folderId = folder.id)

fun favoriteFolderStableKey(isCollected: Boolean, isSeason: Boolean, folderId: Long): String =
    "${if (isCollected) "sub" else "own"}:${if (isSeason) "season" else "fav"}:$folderId"

/** 远端收藏夹总览：严格区分「我创建的」与「我收藏的」，顺序完全以 B 站远端返回为准。 */
data class FavoriteFoldersOverview(
    val created: List<BilibiliFavoriteFolder>,
    val collected: List<BilibiliFavoriteFolder>,
    val collectedError: String? = null,
)

/** B 站远端收藏夹与夹内视频仓：统一承担分页拉取、叠层双封面缓存、远端写操作及跨页变更广播。 */
class FavoriteFoldersRepository(
    private val api: BilibiliApi,
) {
    private val mutableMutations = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val mutations: SharedFlow<Unit> = mutableMutations.asSharedFlow()

    private val coverPairCache = HashMap<String, Pair<String, String>>()
    private val folderCache = HashMap<String, BilibiliFavoriteFolder>()
    private val lastCollectedByMid = HashMap<Long, List<BilibiliFavoriteFolder>>()

    @Synchronized
    fun cachedFolder(isCollected: Boolean, isSeason: Boolean, folderId: Long): BilibiliFavoriteFolder? =
        folderCache[favoriteFolderStableKey(isCollected, isSeason, folderId)]

    @Synchronized
    fun cachedCoverPair(folder: BilibiliFavoriteFolder): Pair<String, String>? =
        coverPairCache[favoriteFolderStableKey(folder)]

    @Synchronized
    fun clear() {
        coverPairCache.clear()
        folderCache.clear()
        lastCollectedByMid.clear()
    }

    suspend fun loadFoldersOverview(
        mid: Long,
        clearCoverCache: Boolean = false,
    ): FavoriteFoldersOverview {
        if (clearCoverCache) {
            synchronized(this) { coverPairCache.clear() }
        }
        val (rawCreated, collectedResult) = coroutineScope {
            val createdDeferred = async {
                fetchAllPages(maxPages = 10) { page ->
                    api.createdFavoriteFoldersDetailed(upMid = mid, page = page, pageSize = FOLDERS_PAGE_SIZE)
                }
            }
            val collectedDeferred = async {
                runCatching {
                    fetchAllPages(maxPages = 5) { page ->
                        api.collectedFavoriteFolders(upMid = mid, page = page, pageSize = FOLDERS_PAGE_SIZE)
                    }
                }.onFailure { if (it is CancellationException) throw it }
            }
            createdDeferred.await() to collectedDeferred.await()
        }

        val orderedCreated = pinDefaultFirst(rawCreated.distinctBy(::favoriteFolderStableKey))
        val collectedError = collectedResult.exceptionOrNull()?.let { it.message ?: "收藏内容加载失败" }
        val rawCollected = collectedResult.getOrElse {
            synchronized(this) { lastCollectedByMid[mid].orEmpty() }
        }.distinctBy(::favoriteFolderStableKey)

        return synchronized(this) {
            if (collectedResult.isSuccess) {
                lastCollectedByMid[mid] = rawCollected
            }
            val hydratedCreated = orderedCreated.map(::applyCachedCovers).also(::cacheFolders)
            val hydratedCollected = rawCollected.map(::applyCachedCovers).also(::cacheFolders)
            FavoriteFoldersOverview(
                created = hydratedCreated,
                collected = hydratedCollected,
                collectedError = collectedError,
            )
        }
    }

    suspend fun loadFolderCoverPreview(folder: BilibiliFavoriteFolder): Pair<Pair<String, String>, Int>? {
        val page = runCatching {
            if (folder.isSeason) {
                api.collectedSeasonResources(seasonId = folder.id, page = 1, pageSize = 3)
            } else {
                api.favoriteFolderResources(
                    mediaId = folder.id,
                    page = 1,
                    pageSize = 3,
                    order = FavoriteFolderSortOrder.MTIME,
                    isCollected = folder.isCollected,
                )
            }
        }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: return null

        val validCovers = page.items.mapNotNull { it.coverUrl.takeIf(String::isNotBlank) }
        val primary = validCovers.firstOrNull()
            ?: page.folder?.coverUrl?.takeIf(String::isNotBlank)
            ?: folder.coverUrl
        val secondary = validCovers.drop(1).firstOrNull { it != primary }
            ?: validCovers.getOrNull(1).orEmpty()
        val key = favoriteFolderStableKey(folder)
        val count = page.folder?.mediaCount?.takeIf { it > 0 } ?: folder.mediaCount
        synchronized(this) {
            coverPairCache[key] = primary to secondary
            folderCache[key]?.let { existing ->
                folderCache[key] = existing.copy(
                    coverUrl = primary.ifBlank { existing.coverUrl },
                    secondaryCoverUrl = secondary,
                    mediaCount = count,
                )
            }
        }
        return (primary to secondary) to count
    }

    suspend fun loadResources(
        folderId: Long,
        isSeason: Boolean,
        isCollected: Boolean,
        page: Int,
        pageSize: Int = RESOURCES_PAGE_SIZE,
        keyword: String = "",
        order: FavoriteFolderSortOrder = FavoriteFolderSortOrder.MTIME,
    ): FavoriteResourcesPage =
        if (isSeason) {
            api.collectedSeasonResources(seasonId = folderId, page = page, pageSize = pageSize)
        } else {
            api.favoriteFolderResources(
                mediaId = folderId,
                page = page,
                pageSize = pageSize,
                keyword = keyword,
                order = order,
                isCollected = isCollected,
            )
        }

    suspend fun loadTargetCreatedFolders(): List<BilibiliFavoriteFolder> =
        api.createdFavoriteFolders()

    suspend fun loadVideoFolders(bvid: String, aid: Long = 0L): List<BilibiliFavoriteFolder> {
        val resolvedAid = aid.takeIf { it > 0L } ?: BilibiliIdCodec.bvidToAid(bvid)
        return api.createdFavoriteFolders(rid = resolvedAid)
    }

    suspend fun sortCreatedFolders(folderIds: List<Long>) {
        api.sortFavoriteFolders(folderIds)
    }

    suspend fun sortResources(mediaId: Long, sortSpec: String) {
        api.sortFavoriteResources(mediaId = mediaId, sortSpec = sortSpec)
        invalidateCreatedCover(mediaId)
        mutableMutations.tryEmit(Unit)
    }

    suspend fun removeResources(mediaId: Long, resources: List<Pair<Long, Int>>) {
        api.batchRemoveFavoriteResources(mediaId = mediaId, resources = resources)
        invalidateCreatedCover(mediaId)
        mutableMutations.tryEmit(Unit)
    }

    suspend fun copyOrMoveResources(
        srcMediaId: Long,
        tarMediaId: Long,
        resources: List<Pair<Long, Int>>,
        move: Boolean,
    ) {
        api.copyOrMoveFavoriteResources(
            srcMediaId = srcMediaId,
            tarMediaId = tarMediaId,
            mid = 0L,
            resources = resources,
            move = move,
        )
        invalidateCreatedCover(srcMediaId)
        invalidateCreatedCover(tarMediaId)
        mutableMutations.tryEmit(Unit)
    }

    suspend fun dealFavoriteForVideo(
        aid: Long,
        bvid: String,
        addFolderIds: List<Long> = emptyList(),
        delFolderIds: List<Long> = emptyList(),
    ) {
        api.dealFavoriteResource(
            aid = aid,
            addFolderIds = addFolderIds,
            delFolderIds = delFolderIds,
            bvid = bvid,
        )
        (addFolderIds + delFolderIds).forEach(::invalidateCreatedCover)
        mutableMutations.tryEmit(Unit)
    }

    suspend fun unfavAllForVideo(aid: Long, bvid: String) {
        api.unfavAllResource(aid = aid, bvid = bvid)
        synchronized(this) { coverPairCache.clear() }
        mutableMutations.tryEmit(Unit)
    }

    suspend fun createFavoriteFolder(title: String, privacy: Int = 0): BilibiliFavoriteFolder {
        val created = api.createFavoriteFolder(title = title, privacy = privacy)
        mutableMutations.tryEmit(Unit)
        return created
    }

    private fun invalidateCreatedCover(folderId: Long) {
        synchronized(this) {
            coverPairCache.remove(favoriteFolderStableKey(isCollected = false, isSeason = false, folderId = folderId))
        }
    }

    private fun applyCachedCovers(folder: BilibiliFavoriteFolder): BilibiliFavoriteFolder {
        val cached = coverPairCache[favoriteFolderStableKey(folder)] ?: return folder
        return folder.copy(
            coverUrl = cached.first.ifBlank { folder.coverUrl },
            secondaryCoverUrl = cached.second.ifBlank { folder.secondaryCoverUrl },
        )
    }

    private fun cacheFolders(folders: List<BilibiliFavoriteFolder>) {
        for (folder in folders) {
            folderCache[favoriteFolderStableKey(folder)] = folder
        }
    }

    private suspend fun fetchAllPages(
        maxPages: Int,
        loader: suspend (Int) -> Pair<List<BilibiliFavoriteFolder>, Boolean>,
    ): List<BilibiliFavoriteFolder> {
        val result = ArrayList<BilibiliFavoriteFolder>()
        var page = 1
        while (page <= maxPages) {
            val (items, hasMore) = loader(page)
            result.addAll(items)
            if (!hasMore || items.isEmpty()) break
            page += 1
        }
        return result
    }

    companion object {
        private const val FOLDERS_PAGE_SIZE = 20
        private const val RESOURCES_PAGE_SIZE = 20

        /** 保持 B 站远端顺序，同时保证默认收藏夹恒置首位。 */
        fun pinDefaultFirst(created: List<BilibiliFavoriteFolder>): List<BilibiliFavoriteFolder> {
            val defaultFolder = created.firstOrNull { !it.isCollected && it.isDefault } ?: return created
            return listOf(defaultFolder) + created.filterNot {
                favoriteFolderStableKey(it) == favoriteFolderStableKey(defaultFolder)
            }
        }
    }
}
