package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.*
import io.github.solitaire.spwlyrics.storage.*
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class LyricsLoadCoordinatorTest {
    @TempDir lateinit var directory: Path

    @Test fun plainHostLyricsUseCurrentDurationAndPreserveText() {
        val query = TrackQuery("Song", listOf("Singer"), "")
        val plain = LyricsDocument(LyricsSource.LOCAL, LyricsFormat.PLAIN,
            listOf(LyricLine(text = "Original", translation = "Translation", romanization = "Romanized")))
        LyricsLoadCoordinator(FileLyricsCache(directory), LyricsResolver(emptyList()), object : LyricsRefreshBridge {
            override fun reloadCurrentLyrics() = true
        }).use { coordinator ->
            fun load(duration: Long?) = coordinator.onLoad(query.copy(durationMs = duration),
                LyricsLoadPhase.BEFORE_LOCAL, AutomaticReplacementPolicy.MANUAL_ONLY, localTtml = { plain })
            assertEquals("[00:00.000]Original[99:59.999]", load(null)?.lines()?.first())
            assertEquals(listOf("[00:00.000]Original[02:00.500]", "[00:00.000]Translation",
                "[00:00.000]Romanized"), load(120500)?.lines())
        }
    }

    @Test fun lateCacheLookupCannotReturnPreviousTrackLyrics() {
        val first = TrackQuery("A", listOf("artist"), "album", path = "D:/A.flac")
        val second = first.copy(title = "B", path = "D:/B.flac")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fileCache = FileLyricsCache(directory)
        val cache = object : LyricsCache by fileCache {
            override fun getSelection(query: TrackQuery): ManualOverride? {
                if (query == first) {
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
                return null
            }
        }
        val worker = Executors.newSingleThreadExecutor()
        val coordinator = LyricsLoadCoordinator(cache, LyricsResolver(emptyList()), object : LyricsRefreshBridge {
            override fun reloadCurrentLyrics() = true
        })
        try {
            val old = worker.submit<String?> {
                coordinator.onLoad(first, LyricsLoadPhase.BEFORE_LOCAL, AutomaticReplacementPolicy.MANUAL_ONLY,
                    localTtml = { document("A") })
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertNotNull(coordinator.onLoad(second, LyricsLoadPhase.BEFORE_LOCAL,
                AutomaticReplacementPolicy.MANUAL_ONLY, localTtml = { document("B") }))
            release.countDown()
            assertNull(old.get(5, TimeUnit.SECONDS))
            assertEquals(second, coordinator.currentQuery())
        } finally {
            release.countDown()
            coordinator.close()
            worker.shutdownNow()
        }
    }

    @Test fun staleExternalSelectionCannotChangeReplayedTrack() {
        val first = TrackQuery("A", listOf("artist"), "album", playbackProvider = "test",
            playbackUri = "urn:test:A", playbackSessionId = "session", playbackTrackRevision = 1)
        val replay = first.copy(playbackTrackRevision = 3)
        LyricsLoadCoordinator(FileLyricsCache(directory), LyricsResolver(emptyList()), object : LyricsRefreshBridge {
            override fun reloadCurrentLyrics() = true
        }).use { coordinator ->
            coordinator.onLoad(first, LyricsLoadPhase.BEFORE_LOCAL, AutomaticReplacementPolicy.MANUAL_ONLY)
            coordinator.onLoad(replay, LyricsLoadPhase.BEFORE_LOCAL, AutomaticReplacementPolicy.MANUAL_ONLY)
            assertFalse(coordinator.useLocal(first))
            assertTrue(coordinator.useLocal(replay))
        }
    }

    @Test fun overlappingSameTrackReadsOnlyPublishTheMostRecentRequestInEitherCompletionOrder() {
        val query = TrackQuery("Fixture", listOf("Artist"), "", path = "D:/fixture.flac")
        for (olderFirst in listOf(true, false)) {
            LyricsLoadCoordinator(FileLyricsCache(directory), LyricsResolver(emptyList()), object : LyricsRefreshBridge {
                override fun reloadCurrentLyrics() = true
            }).use { coordinator ->
                Executors.newFixedThreadPool(2).use { workers ->
                    val started = List(2) { CountDownLatch(1) }
                    val release = List(2) { CountDownLatch(1) }
                    try {
                        val calls = List(2) { index ->
                            workers.submit<String?> {
                                coordinator.onLoad(query, LyricsLoadPhase.BEFORE_LOCAL,
                                    AutomaticReplacementPolicy.MANUAL_ONLY, localTtml = {
                                        started[index].countDown()
                                        check(release[index].await(5, TimeUnit.SECONDS))
                                        document("fixture-$index")
                                    })
                            }.also { assertTrue(started[index].await(5, TimeUnit.SECONDS)) }
                        }
                        for (index in if (olderFirst) listOf(0, 1) else listOf(1, 0)) {
                            release[index].countDown()
                            val result = calls[index].get(5, TimeUnit.SECONDS)
                            if (index == 0) assertNull(result) else assertContains(result.orEmpty(), "fixture-1")
                        }
                    } finally {
                        release.forEach(CountDownLatch::countDown)
                    }
                }
            }
        }
    }

    @Test fun blockedSidecarDoesNotDelayNextTrackOrShutdown() {
        for (close in listOf(false, true)) {
            val older = TrackQuery("A", listOf("artist"), "album", path = "D:/A.flac")
            val newer = older.copy(title = "B", path = "D:/B.flac")
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val coordinator = LyricsLoadCoordinator(FileLyricsCache(directory), LyricsResolver(emptyList()), object : LyricsRefreshBridge {
                override fun reloadCurrentLyrics() = true
            })
            Executors.newFixedThreadPool(2).use { pool ->
                try {
                    val first = pool.submit<String?> {
                        coordinator.onLoad(older, LyricsLoadPhase.BEFORE_LOCAL, AutomaticReplacementPolicy.MANUAL_ONLY,
                            localTtml = {
                                entered.countDown()
                                check(release.await(6, TimeUnit.SECONDS))
                                document("old text")
                            })
                    }
                    assertTrue(entered.await(3, TimeUnit.SECONDS))
                    val next = pool.submit<String?> {
                        if (close) { coordinator.close(); null }
                        else coordinator.onLoad(newer, LyricsLoadPhase.BEFORE_LOCAL,
                            AutomaticReplacementPolicy.MANUAL_ONLY, localTtml = { document("new text") })
                    }
                    val result = next.get(3, TimeUnit.SECONDS)
                    if (!close) assertTrue("new text" in result.orEmpty())
                    assertEquals(if (close) null else newer, coordinator.currentQuery())
                    release.countDown()
                    assertNull(first.get(3, TimeUnit.SECONDS))
                } finally {
                    release.countDown()
                    if (!close) coordinator.close()
                }
            }
        }
    }

    private fun document(text: String) = LyricsDocument(LyricsSource.LOCAL, LyricsFormat.LRC,
        listOf(LyricLine(startMs = 0, endMs = 1_000, text = text)))
}
