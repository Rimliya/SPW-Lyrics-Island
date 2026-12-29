package io.github.solitaire.spwlyrics.integration.batchui

import io.github.solitaire.spwlyrics.application.LyricsBatchItem
import io.github.solitaire.spwlyrics.application.LyricsBatchItemState.*
import io.github.solitaire.spwlyrics.domain.TrackQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BatchTrackFilterTest {
    private val tracks = listOf(WAITING, COMPLETED, CACHED, FAILED, SEARCHING, EXCLUDED, CANCELLED).mapIndexed { i, state ->
        LyricsBatchItem(TrackQuery("Sample $i", listOf(if (i % 2 == 0) "青" else "蓝"), "Demo"), state)
    }
    private val keys = tracks.map { it.query.key }

    @Test fun searchAppliesAllTokensBeforeCountingEachStatus() {
        val view = BatchTrackFilter(tracks, BatchTab.PENDING, "  青  sAMPLE\t demo  ")
        assertEquals(listOf(4, 3, 1, 0), BatchTab.entries.map(view::count))
        assertEquals(listOf(0, 4, 6), List(view.size) { view[it] })
        assertEquals(1, view.following)
        assertEquals(setOf(keys[0], keys[4], keys[6]), view.visibleKeys(keys))
        assertFailsWith<IllegalArgumentException> { view[view.size] }
    }

    @Test fun cachedAndNewlyCompletedShareATabAndExcludedOnlyAppearsInAll() {
        val view = BatchTrackFilter(tracks, BatchTab.SUCCEEDED, "")
        assertEquals(listOf(7, 3, 2, 1), BatchTab.entries.map(view::count))
        assertEquals(listOf(1, 2), List(view.size) { view[it] })
        assertEquals(-1, view.following)
        assertEquals(setOf(keys[3]), BatchTrackFilter(tracks, BatchTab.FAILED, "").visibleKeys(keys))
        assertEquals(keys.toSet(), BatchTrackFilter(tracks, BatchTab.ALL, "  ").visibleKeys(keys))
    }

    @Test fun noMatchesNeverPointsAtTheFirstSong() {
        val view = BatchTrackFilter(tracks, BatchTab.ALL, "missing")
        assertEquals(0, view.size)
        assertEquals(-1, view.following)
        assertEquals(emptySet(), view.visibleKeys(keys))
    }
}
