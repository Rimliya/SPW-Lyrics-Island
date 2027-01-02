// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.*
import java.awt.Dimension
import kotlin.math.ceil

/** Measures a variable number of lyric and translation rows as one animated island body. */
class IslandLyricsLayout private constructor(snapshot: PlaybackSnapshot, private val settings: IslandSettings,
                                             selectedLines: List<LyricLine>) {
    val blocks = selectedLines
        .map { IslandTextBlock(snapshot, settings, it) }
        .ifEmpty { listOf(IslandTextBlock(snapshot, settings, null)) }
    private val rowGap = if (blocks.size > 1) maxOf(8f, settings.fontSize * .36f) else 0f
    private val contentHeight = blocks.sumOf { it.height.toDouble() }.toFloat() + rowGap * (blocks.size - 1)
    private val contentLayout = IslandContentLayout.from(
        blocks.first().mainLineHeight, settings.showsSides
    )
    val preferredHeight = maxOf(settings.fontSize + 28, ceil(contentHeight + 28).toInt(),
        contentLayout.minimumLyricHeight)

    data class Row(val block: IslandTextBlock, val mainBaseline: Float, val subBaseline: Float)

    fun rows(areaHeight: Float): List<Row> {
        var top = (areaHeight - contentHeight) / 2
        return blocks.map { block ->
            val row = Row(block, top - block.shapedMain.top,
                top + block.shapedMain.height + block.gap - (block.shapedSub?.top ?: 0f))
            top += block.height + rowGap
            row
        }
    }

    private val naturalWidth = run {
        val motionPad = if (settings.karaoke && blocks.any { it.timedWords.isNotEmpty() })
            settings.fontSize * .32f else 0f
        val needed = ceil(blocks.maxOf { maxOf(it.shapedMain.width + motionPad, it.shapedSub?.width ?: 0f) } +
            contentLayout.textInset * 2).toInt()
        maxOf(needed, IslandContentLayout.MINIMUM_WIDTH)
    }
    private val height = if (settings.heightMode == IslandHeightMode.FIXED) settings.fixedHeight else preferredHeight
    private val frameInset = ceil(IslandGeometry.frameInset(
        height.toDouble(), settings.shape, settings.cornerRoundness
    )).toInt()

    fun size(maxWidth: Int): Dimension {
        val limit = (maxWidth - frameInset * 2).coerceAtLeast(1)
        val safeWidth = if (settings.fixedWidth) limit else naturalWidth.coerceAtMost(limit)
        return Dimension((safeWidth + frameInset * 2).coerceAtMost(maxWidth.coerceAtLeast(1)), height)
    }

    class Cache {
        private val activeLyrics = ActiveLyrics()
        private data class Key(val lines: List<LyricLine>, val title: String?, val wordTiming: Boolean,
                               val settings: IslandSettings) {
            // Equality still compares every line when keys collide.
            override fun hashCode(): Int {
                var hash = 31 * lines.firstOrNull()?.startMs.hashCode() + lines.size
                hash = 31 * hash + title.hashCode()
                hash = 31 * hash + wordTiming.hashCode()
                return 31 * hash + settings.hashCode()
            }
        }
        private class LayoutEntry(val key: Key, val layout: IslandLyricsLayout)
        @Volatile private var recent: LayoutEntry? = null
        private val cache = object : LinkedHashMap<Key, LayoutEntry>(16, .75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, LayoutEntry>) = size > 24
        }

        fun forSnapshot(snapshot: PlaybackSnapshot, settings: IslandSettings,
                        lines: List<LyricLine> = activeLyrics.select(snapshot, settings.experimentalMultiLine)): IslandLyricsLayout {
            // The preparation worker also uses this cache. Publish the key and measured layout
            // together, so steady frames need neither the LRU lock nor a hash of every timed word.
            val line = snapshot.line
            // Empty selection from a document can mean the last line expired.
            val selected = if (lines.isEmpty() && snapshot.lyrics.isEmpty() && line != null) listOf(line) else lines
            val title = snapshot.track?.title
            val timing = snapshot.usesWordTiming
            recent?.let { hit ->
                val key = hit.key
                if (key.lines == selected && key.title == title && key.wordTiming == timing && key.settings == settings)
                    return hit.layout
            }
            val key = Key(selected, title, timing, settings)
            synchronized(cache) { cache[key]?.let { recent = it; return it.layout } }
            // Cold font measurement also runs on the preparation worker; never hold the cache lock for it.
            val measured = IslandLyricsLayout(snapshot, settings, selected)
            return synchronized(cache) { cache.getOrPut(key) { LayoutEntry(key, measured) }.also { recent = it }.layout }
        }
    }
}
