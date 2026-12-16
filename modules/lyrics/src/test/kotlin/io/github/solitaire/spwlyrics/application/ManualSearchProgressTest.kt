package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.*
import io.github.solitaire.spwlyrics.provider.LyricsProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ManualSearchProgressTest {
    private val query = TrackQuery("Example", listOf("Example Artist"), "Album")
    private val item = LyricsCandidate(LyricsSource.QQ, "song", query.title, query.artists)
    private val document = LyricsDocument(LyricsSource.QQ, LyricsFormat.LRC, listOf(
        LyricLine(startMs = 0, endMs = 1_000, text = "first"),
        LyricLine(startMs = 1_000, endMs = 2_000, text = "second"),
    ))

    @Test fun candidatesAreUsableBeforeSlowProviderOrDownloadCompletes() {
        val shown = CountDownLatch(1)
        val slow = CountDownLatch(1)
        val fetching = CountDownLatch(1)
        val release = CountDownLatch(1)
        val downloads = AtomicInteger()
        val fast = object : LyricsProvider {
            override val source = LyricsSource.QQ
            override fun search(query: TrackQuery, keywords: String, limit: Int) =
                List(8) { item.copy(remoteId = "song-$it") }
            override fun fetch(candidate: LyricsCandidate): LyricsDocument {
                downloads.incrementAndGet()
                fetching.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return document
            }
        }
        val blocked = object : LyricsProvider {
            override val source = LyricsSource.NETEASE
            override fun search(query: TrackQuery, keywords: String, limit: Int): List<LyricsCandidate> {
                slow.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return emptyList()
            }
            override fun fetch(candidate: LyricsCandidate) = null
        }
        ProviderTaskPool(2).use { providers ->
            val inspector = ManualCandidateInspector()
            val search = ManualLyricsSearch(providers, inspector)
            Executors.newFixedThreadPool(2).use { callers ->
                val running = callers.submit<List<CandidateScore>> {
                    search.searchProgressively(listOf(fast, blocked), query, "song", Long.MAX_VALUE, {}) { rows ->
                        if (rows.size == 8 && rows.all { it.candidate.qualityHint == null }) shown.countDown()
                    }
                }
                try {
                    assertTrue(slow.await(2, TimeUnit.SECONDS))
                    assertTrue(shown.await(2, TimeUnit.SECONDS))
                    assertTrue(fetching.await(2, TimeUnit.SECONDS))
                    val preview = callers.submit<LyricsDocument?> {
                        inspector.fetch(ManualCandidateRequest(fast, item.copy(remoteId = "song-0")))
                    }
                    release.countDown()
                    assertEquals(document, preview.get(3, TimeUnit.SECONDS))
                    val result = running.get(3, TimeUnit.SECONDS)
                    assertEquals(2, result.count { it.candidate.qualityHint != null })
                    assertEquals(2, downloads.get())
                } finally {
                    release.countDown()
                }
            }
        }
    }

    @Test fun supersededSearchInterruptsOutstandingInspections() {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val provider = object : LyricsProvider {
            override val source = LyricsSource.QQ
            override fun search(query: TrackQuery, keywords: String, limit: Int) = listOf(item)
            override fun fetch(candidate: LyricsCandidate): LyricsDocument? {
                started.countDown()
                try { CountDownLatch(1).await(6, TimeUnit.SECONDS) }
                catch (_: InterruptedException) { stopped.countDown() }
                return null
            }
        }
        ProviderTaskPool().use { pool ->
            Executors.newSingleThreadExecutor().use { caller ->
                val run = caller.submit {
                    ManualLyricsSearch(pool, ManualCandidateInspector()).search(listOf(provider), query, "cancel") {}
                }
                assertTrue(started.await(3, TimeUnit.SECONDS))
                assertTrue(run.cancel(true))
                assertTrue(stopped.await(2, TimeUnit.SECONDS))
            }
        }
    }
}
