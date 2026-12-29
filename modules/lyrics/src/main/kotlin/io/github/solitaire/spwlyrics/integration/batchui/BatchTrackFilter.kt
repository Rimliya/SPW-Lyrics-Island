package io.github.solitaire.spwlyrics.integration.batchui

import io.github.solitaire.spwlyrics.application.LyricsBatchItem
import io.github.solitaire.spwlyrics.application.LyricsBatchItemState
import io.github.solitaire.spwlyrics.domain.TrackQuery

internal enum class BatchTab(val title: String) {
    ALL("全部"), PENDING("待处理"), SUCCEEDED("已缓存"), FAILED("失败")
}

private fun categoryOf(state: LyricsBatchItemState): BatchTab? = when (state) {
    LyricsBatchItemState.WAITING, LyricsBatchItemState.SEARCHING, LyricsBatchItemState.CANCELLED -> BatchTab.PENDING
    LyricsBatchItemState.COMPLETED, LyricsBatchItemState.CACHED -> BatchTab.SUCCEEDED
    LyricsBatchItemState.FAILED -> BatchTab.FAILED
    LyricsBatchItemState.EXCLUDED -> null
}

/** Keep original indices for selection, keyboard focus and progress updates. */
internal class BatchTrackFilter(items: List<LyricsBatchItem>, tab: BatchTab, search: String) {
    private val counts = IntArray(BatchTab.entries.size)
    private val indices = IntArray(items.size)
    val size: Int
    val following: Int

    init {
        val terms = search.trim().split(WHITESPACE).filter(String::isNotEmpty)
        var total = 0
        var target = -1
        items.forEachIndexed { index, item ->
            if (!terms.all { item.query.matches(it) }) return@forEachIndexed
            val category = categoryOf(item.state)
            counts[BatchTab.ALL.ordinal]++
            if (category != null) counts[category.ordinal]++
            if (tab == BatchTab.ALL || category == tab) {
                if (item.state == LyricsBatchItemState.SEARCHING) target = total
                indices[total++] = index
            }
        }
        size = total
        following = target
    }

    operator fun get(index: Int): Int {
        require(index in 0 until size)
        return indices[index]
    }

    fun count(tab: BatchTab): Int = counts[tab.ordinal]

    fun visibleKeys(keys: List<String>): Set<String> =
        (0 until size).mapTo(linkedSetOf()) { keys[indices[it]] }

    private fun TrackQuery.matches(term: String) = title.contains(term, ignoreCase = true) ||
        artists.any { it.contains(term, ignoreCase = true) } || album.contains(term, ignoreCase = true)

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
