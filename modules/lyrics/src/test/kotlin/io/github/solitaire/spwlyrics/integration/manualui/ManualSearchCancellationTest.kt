package io.github.solitaire.spwlyrics.integration.manualui

import io.github.solitaire.spwlyrics.application.ResolvedLyrics
import io.github.solitaire.spwlyrics.domain.*
import io.github.solitaire.spwlyrics.provider.ProviderCancellation
import java.awt.EventQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue

class ManualSearchCancellationTest {
    @Test fun supersededSearchAndPreviewReleaseTheirWorkers() {
        val query = TrackQuery("first", emptyList(), "")
        val first = MatchEngine.score(query, LyricsCandidate(LyricsSource.QQ, "1", "first", emptyList()))
        val second = MatchEngine.score(query, first.candidate.copy(remoteId = "2"))
        val searching = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val previewing = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        val secondPreview = CountDownLatch(1)
        val operations = object : ManualSearchOperations {
            override fun currentQuery() = query
            override fun applied(query: TrackQuery) = null
            override fun search(query: TrackQuery, keywords: String, source: LyricsSource?,
                                onStatus: (ProviderSearchStatus) -> Unit): List<CandidateScore> {
                if (keywords == "first") {
                    searching.countDown()
                    try { Thread.sleep(10_000) }
                    catch (_: InterruptedException) { interrupted.countDown() }
                    return emptyList()
                }
                return listOf(first, second)
            }
            override fun preview(candidate: LyricsCandidate): ResolvedLyrics? {
                if (candidate == first.candidate) {
                    ProviderCancellation.registerConnection(disconnected::countDown).use {
                        previewing.countDown()
                        // Simulate a socket that only unblocks after disconnect.
                        try { disconnected.await(5, TimeUnit.SECONDS) }
                        catch (_: InterruptedException) { disconnected.await(5, TimeUnit.SECONDS) }
                    }
                } else secondPreview.countDown()
                return null
            }
            override fun automatic(query: TrackQuery): ResolvedLyrics? = null
            override fun delay(query: TrackQuery) = 0
            override fun apply(query: TrackQuery, candidate: LyricsCandidate, content: io.github.solitaire.spwlyrics.domain.LyricsPlaybackContent) = error("unexpected write")
            override fun useLocal(query: TrackQuery) = error("unexpected write")
            override fun useAutomatic(query: TrackQuery) = error("unexpected write")
            override fun setDelay(query: TrackQuery, delayMs: Int) = error("unexpected write")
            override fun metadata(candidate: LyricsCandidate) = candidate
            override fun editMetadata(query: TrackQuery, candidate: LyricsCandidate, document: LyricsDocument?,
                                      preserveDraft: Boolean) = error("unexpected write")
        }
        val controller = ManualSearchController(operations)
        try {
            EventQueue.invokeAndWait { controller.searchMetadata(query) }
            assertTrue(searching.await(5, TimeUnit.SECONDS))
            EventQueue.invokeAndWait { controller.keywords("second"); controller.search() }
            assertTrue(interrupted.await(5, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (previewing.count > 0 && System.nanoTime() < deadline) {
                EventQueue.invokeAndWait { if (controller.state.candidates.size == 2) controller.select(first) }
                previewing.await(10, TimeUnit.MILLISECONDS)
            }
            assertTrue(previewing.count == 0L)
            EventQueue.invokeAndWait { controller.select(second) }
            assertTrue(disconnected.await(5, TimeUnit.SECONDS))
            assertTrue(secondPreview.await(5, TimeUnit.SECONDS))
            EventQueue.invokeAndWait { check(controller.state.selected?.candidate?.remoteId == "2") }
        } finally { EventQueue.invokeAndWait { controller.close() } }
    }
}
