package com.smdaf.app.feature.search

import com.smdaf.app.domain.DiscoverFeedItem

/** 单列发现页渲染项：横版单卡或 2 / 4 条竖屏拼图组。 */
sealed interface DiscoverSingleColumnEntry {
    val key: String
    data class Horizontal(val item: DiscoverFeedItem) : DiscoverSingleColumnEntry { override val key get() = "h:${item.candidate.bvid}" }
    data class VerticalGroup(val groupId: Int, val items: List<DiscoverFeedItem>) : DiscoverSingleColumnEntry { override val key get() = "vg:$groupId" }
}

/** 单列混排状态：竖屏优先 4 条一组（不足减为 2 条，剩 1 条暂存），至少间隔 4 条横版均匀插入，绝不连续放置，续载只追加尾部。 */
internal data class DiscoverSingleColumnFeedState(
    val entries: List<DiscoverSingleColumnEntry> = emptyList(),
    val pendingVerticals: List<DiscoverFeedItem> = emptyList(),
    val trailingHorizontals: Int = 0,
    val nextGroupId: Int = 1,
) {
    fun resetForRefresh() = DiscoverSingleColumnFeedState(nextGroupId = nextGroupId)

    fun append(incoming: List<DiscoverFeedItem>): DiscoverSingleColumnFeedState {
        if (incoming.isEmpty()) return this
        val (newVerticals, horizontals) = incoming.partition { it.candidate.resolvedIsVertical }
        val verticals = pendingVerticals + newVerticals
        val candidateSizes = buildList { repeat(verticals.size / 4) { add(4) }; if (verticals.size % 4 >= 2) add(2) }
        val hTotal = horizontals.size
        val firstNeed = (MIN_GAP - trailingHorizontals).coerceAtLeast(0)
        val maxGroups = when {
            candidateSizes.isEmpty() -> 0
            entries.isEmpty() && hTotal < MIN_GAP -> 1
            hTotal < firstNeed -> 0
            else -> 1 + (hTotal - firstNeed) / MIN_GAP
        }
        val groups = candidateSizes.take(maxGroups)
        val out = entries.toMutableList()
        var hIdx = 0; var vIdx = 0; var gap = trailingHorizontals; var gid = nextGroupId

        for (g in groups.indices) {
            val remG = groups.size - g; val remH = hTotal - hIdx
            val minNeed = if (entries.isEmpty() && g == 0 && hTotal < MIN_GAP) remH else (MIN_GAP - gap).coerceAtLeast(0)
            val maxNeed = (remH - (remG - 1) * MIN_GAP).coerceAtLeast(minNeed)
            val emitH = ((gap + remH) / (remG + 1) - gap).coerceAtLeast(0).coerceIn(minNeed, maxNeed)
            repeat(emitH) { out += DiscoverSingleColumnEntry.Horizontal(horizontals[hIdx++]); gap++ }
            val size = groups[g]
            out += DiscoverSingleColumnEntry.VerticalGroup(gid++, verticals.subList(vIdx, vIdx + size))
            vIdx += size; gap = 0
        }
        while (hIdx < hTotal) { out += DiscoverSingleColumnEntry.Horizontal(horizontals[hIdx++]); gap++ }
        return DiscoverSingleColumnFeedState(out, verticals.drop(vIdx), gap, gid)
    }

    fun removeWhere(predicate: (DiscoverFeedItem) -> Boolean): DiscoverSingleColumnFeedState {
        val pending = ArrayDeque(pendingVerticals.filterNot(predicate))
        val out = ArrayList<DiscoverSingleColumnEntry>(entries.size)
        fun push(e: DiscoverSingleColumnEntry) {
            val prev = out.lastOrNull()
            if (e is DiscoverSingleColumnEntry.VerticalGroup && prev is DiscoverSingleColumnEntry.VerticalGroup) {
                if (prev.items.size + e.items.size <= 4) out[out.lastIndex] = prev.copy(items = prev.items + e.items)
                else e.items.asReversed().forEach(pending::addFirst)
            } else out += e
        }
        for (entry in entries) when (entry) {
            is DiscoverSingleColumnEntry.Horizontal -> if (!predicate(entry.item)) push(entry)
            is DiscoverSingleColumnEntry.VerticalGroup -> {
                val kept = entry.items.filterNot(predicate)
                when (kept.size) {
                    0 -> Unit
                    1 -> if (pending.isNotEmpty()) push(entry.copy(items = listOf(kept[0], pending.removeFirst()))) else pending.addFirst(kept[0])
                    2, 4 -> push(entry.copy(items = kept))
                    3 -> if (pending.isNotEmpty()) push(entry.copy(items = kept + pending.removeFirst()))
                        else { push(entry.copy(items = kept.take(2))); pending.addFirst(kept[2]) }
                }
            }
        }
        return copy(entries = out, pendingVerticals = pending.toList(), trailingHorizontals = out.takeLastWhile { it is DiscoverSingleColumnEntry.Horizontal }.size)
    }

    private companion object { const val MIN_GAP = 4 }
}
