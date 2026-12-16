package io.github.solitaire.spwlyrics.integration.manualui

import io.github.solitaire.spwlyrics.domain.CandidateScore
import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsSource
import kotlin.test.Test
import kotlin.test.assertEquals

class ManualCandidatePresentationTest {
    @Test
    fun appliedAndAutomaticStayPinnedWithoutDuplicates() {
        val applied = score("applied", .60)
        val automatic = score("automatic", .70)
        val manual = score("manual", .99)
        val list = listOf(manual, automatic, applied)

        assertEquals(listOf(applied, automatic, manual),
            CandidateSort().rows(list, automatic, applied))
        assertEquals(listOf(applied, automatic, manual),
            CandidateSort(CandidateColumn.SCORE).rows(list, automatic, applied))
    }

    @Test
    fun manualRowsStillSortBySelectedColumn() {
        val low = score("low", .20)
        val high = score("high", .90)
        assertEquals(listOf(high, low), CandidateSort(CandidateColumn.SCORE).rows(listOf(low, high), null, null))
    }

    @Test
    fun missingDurationsSortAlongsideLongsInEitherDirection() {
        val missing = score("unknown", .4, null)
        val short = score("short", .6, 120_000L)
        val long = score("long", .8, 600_000L)
        val ascending = CandidateSort().select(CandidateColumn.DURATION)
        val descending = ascending.select(CandidateColumn.DURATION)
        for (rows in listOf(listOf(missing, long, short), listOf(short, missing, long), listOf(long, short, missing))) {
            assertEquals(listOf(missing, short, long), ascending.rows(rows, null, null))
            assertEquals(listOf(long, short, missing), descending.rows(rows, null, null))
        }
        assertEquals(ascending, descending.select(CandidateColumn.DURATION))
    }

    @Test
    fun reversePreferenceKeepsPinsFirstAndDeduplicatesBySourceAndId() {
        val applied = score("pinned", .6)
        val automatic = score("auto", .7)
        val first = score("first", .8)
        val last = score("last", .9)
        val rows = listOf(first, automatic, last, applied)
        val reversed = CandidateSort().select(CandidateColumn.PREFERENCE)
        assertEquals(listOf(applied, automatic, last, first), reversed.rows(rows, automatic, applied))
        assertEquals(listOf(applied, last, automatic, first), reversed.rows(rows, applied.copy(score = .1), applied))
        assertEquals(rows, reversed.select(CandidateColumn.PREFERENCE).rows(rows, null, null))
    }

    @Test
    fun switchingColumnsResetsDirectionAndTiesStayStable() {
        val low = score("low", .1)
        val high = score("high", .9)
        val tied = score("tied", .9)
        val rows = listOf(low, high, tied)
        val scoreSort = CandidateSort(CandidateColumn.TITLE).select(CandidateColumn.SCORE)
        assertEquals(listOf(high, tied, low), scoreSort.rows(rows, null, null))
        assertEquals(rows, scoreSort.select(CandidateColumn.SCORE).rows(rows, null, null))
        assertEquals(listOf(high, low, tied), scoreSort.select(CandidateColumn.TITLE).rows(rows, null, null))
    }

    @Test
    fun restoresDirectionsAndDefaultsForLegacyOrMalformedValues() {
        for (column in CandidateColumn.entries) {
            val default = CandidateSort(column)
            assertEquals(default, CandidateSort.restore(column.name))
            assertEquals(default, CandidateSort.restore(column.name + ":unknown"))
            for (sort in listOf(default, default.select(column))) {
                assertEquals(sort, CandidateSort.restore(sort.storedValue))
            }
        }
        assertEquals(CandidateSort(), CandidateSort.restore("unknown:desc"))
        assertEquals(CandidateSort(), CandidateSort.restore(""))
    }

    @Test
    fun typeFilterClassifiesResultsWithoutChangingRanking() {
        val unknown = score("pending", .8)
        val karaoke = unknown.copy(candidate = unknown.candidate.copy(
            qualityHint = io.github.solitaire.spwlyrics.domain.LyricsQuality.KARAOKE_SYNCED))
        val rows = listOf(unknown, karaoke)
        assertEquals(rows, rows.filter(CandidateType.ALL::matches))
        assertEquals(listOf(unknown), rows.filter(CandidateType.UNKNOWN::matches))
        assertEquals(listOf(karaoke), rows.filter(CandidateType.KARAOKE::matches))
    }

    private fun score(id: String, value: Double, durationMs: Long? = 180_000L) = CandidateScore(
        candidate = LyricsCandidate(
            source = LyricsSource.QQ,
            remoteId = id,
            title = id,
            artists = listOf("artist"),
            album = "album",
            durationMs = durationMs,
        ),
        score = value,
        titleScore = value,
        artistScore = value,
        albumScore = value,
        durationScore = value,
        versionConflict = false,
    )
}
