package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.*
import io.github.solitaire.spwlyrics.provider.LyricsProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Test

class ProgressiveResolutionTest {
    private val query = TrackQuery("Test title", listOf("QA"), "Album", durationMs = 120000)
    private fun candidate(id: String, source: LyricsSource = LyricsSource.QQ) =
        LyricsCandidate(source, id, query.title, query.artists, query.album, query.durationMs)
    private fun doc(source: LyricsSource, words: Boolean) = LyricsDocument(source, LyricsFormat.LRC,
        listOf(LyricLine(1000, 3000, "AB",
            if (words) listOf(LyricWord(1000, 1800, "A"), LyricWord(2000, 3000, "B")) else emptyList())))
    private class Stub(
        val results: List<LyricsCandidate>,
        val load: (LyricsCandidate) -> LyricsDocument?,
    ) : LyricsProvider {
        override val source = results.first().source
        override fun search(query: TrackQuery, keywords: String, limit: Int) = results
        override fun fetch(candidate: LyricsCandidate) = load(candidate)
    }

    @Test fun emitsTheFirstUsableCandidateThenUpgradesWithoutWaitingForTheWholeList() {
        val delivered = CountDownLatch(1)
        val calls = mutableListOf<String>()
        val stub = Stub(listOf("01", "02", "03", "04").map { candidate(it) }) {
            calls += it.remoteId
            when (it.remoteId) {
                "01" -> null
                "02" -> doc(it.source, false)
                "03" -> if (delivered.await(2, TimeUnit.SECONDS)) doc(it.source, true) else null
                else -> error("excess request")
            }
        }
        val ids = mutableListOf<String>()
        LyricsResolver(listOf(stub)).use { resolver ->
            val final = resolver.resolveAutomaticProgressively(query, System.nanoTime() + 1_000_000_000L) {
                ids += it.candidate.remoteId
                delivered.countDown()
            }
            check(final?.candidate?.remoteId == "03")
            check(ids == listOf("02", "03") && calls == listOf("01", "02", "03"))
        }
    }

    @Test fun rejectsConflictingVersionsAndRecordingIdsAndLimitsRequests() {
        val first = candidate("01").copy(externalIds = mapOf("isrc" to "AA-000-11-11111"))
        val conflict = candidate("02").copy(externalIds = mapOf("ISRC" to "BB0001111111"))
        val live = candidate("03").copy(title = "Test title (Live)")
        val wrongLength = candidate("04").copy(durationMs = 160000)
        val calls = mutableListOf<String>()
        val stub = Stub(listOf(first, conflict, live, wrongLength) + (5..9).map { candidate("0$it") }) {
            calls += it.remoteId
            null
        }
        LyricsResolver(listOf(stub)).use { check(it.resolveAutomaticFully(query) == null) }
        check(calls == listOf("01", "05", "06"))
    }

    @Test fun sourceFirstAndTypeFirstRemainDifferent() {
        for (mode in LyricsPriorityMode.entries) {
            val lines = Stub(listOf(candidate("A"))) { doc(it.source, false) }
            val words = Stub(listOf(candidate("B", LyricsSource.NETEASE))) { doc(it.source, true) }
            val prefs = LyricsPreferences(mode = mode, sources = listOf(lines.source, words.source))
            LyricsResolver(listOf(lines, words), preferences = { prefs }).use { resolver ->
                val result = resolver.resolveAutomaticFully(query)
                val expected = if (mode == LyricsPriorityMode.SOURCE_FIRST) "A" else "B"
                check(result?.candidate?.remoteId == expected)
            }
        }
    }

    @Test fun deadlineCancelsAWorkerAfterAPartialResult() {
        val cancelled = CountDownLatch(1)
        val wait = CountDownLatch(1)
        try {
            ProviderTaskPool(1).use { pool ->
                val result = pool.collectProgressively<String>(
                    tasks = listOf({ emit ->
                        emit("first")
                        try { wait.await() } finally { cancelled.countDown() }
                    }),
                    snapshotDeadlineNanos = System.nanoTime(),
                    completionDeadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(1),
                    onSnapshot = {},
                )
                check(result.single().value == "first")
                check(cancelled.await(2, TimeUnit.SECONDS))
            }
        } finally { wait.countDown() }
    }
}
