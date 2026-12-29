package io.github.solitaire.spwlyrics.provider

import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.ProviderSearchPhase
import io.github.solitaire.spwlyrics.domain.TrackQuery
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AmllIndexStoreTest {
    @Test
    fun coldIndexBuildDoesNotBlockTheSearchCaller() {
        val root = Files.createTempDirectory("spw-amll-index")
        val http = BlockingHttp(INDEX)
        val store = AmllIndexStore(root, http, Clock.systemUTC())
        val query = TrackQuery("Song", listOf("Artist"), "Album")
        try {
            val initial = store.search(query, "Song", 10)
            assertTrue(initial.isEmpty())
            assertTrue(http.entered.await(2, TimeUnit.SECONDS))

            val statuses = mutableListOf<ProviderSearchPhase>()
            val statusLatch = CountDownLatch(1)
            val manual = store.searchManual(query, "Song", 10) { status ->
                statuses += status.phase
                if (status.phase == ProviderSearchPhase.AVAILABLE) statusLatch.countDown()
            }
            assertTrue(manual.isEmpty())

            http.release.countDown()
            assertTrue(statusLatch.await(3, TimeUnit.SECONDS))
            assertTrue(awaitResult(store, query))
            val candidate = store.search(query, "Song", 10).single()
            assertEquals(LyricsSource.AMLL, candidate.source)
            assertEquals("${AmllProvider.RAW_BASE}/one.ttml", candidate.context["url"])
            assertTrue(statuses.contains(ProviderSearchPhase.SEARCHING))
        } finally {
            http.release.countDown()
            store.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun freshFullIndexLoadsWithoutNetwork() {
        val root = Files.createTempDirectory("spw-amll-local")
        Files.writeString(root.resolve("raw-lyrics-index.jsonl"), INDEX)
        val http = BlockingHttp(INDEX)
        val store = AmllIndexStore(root, http, Clock.fixed(Instant.parse("2026-10-27T00:00:00Z"), ZoneOffset.UTC))
        val query = TrackQuery("Song", listOf("Artist"), "Album")
        try {
            store.search(query, "Song", 10)
            assertTrue(awaitResult(store, query))
            assertEquals(0, http.calls)
            assertEquals("one.ttml", store.search(query, "Song", 10).single().remoteId)
        } finally {
            http.release.countDown()
            store.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun legacyIndexStaysSearchableWhileFullIndexRefreshes() {
        val root = Files.createTempDirectory("spw-amll-legacy")
        Files.writeString(root.resolve("index.jsonl"), INDEX)
        val http = BlockingHttp(INDEX)
        val store = AmllIndexStore(root, http, Clock.systemUTC())
        val query = TrackQuery("Song", listOf("Artist"), "Album")
        try {
            store.search(query, "Song", 10)
            assertTrue(awaitResult(store, query))
            assertTrue(http.entered.await(2, TimeUnit.SECONDS))
            assertEquals("${AmllProvider.RAW_BASE}/one.ttml", store.search(query, "Song", 10).single().context["url"])

            http.release.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (!Files.isRegularFile(root.resolve("raw-lyrics-index.jsonl")) && System.nanoTime() < deadline) {
                Thread.sleep(20)
            }
            assertTrue(Files.isRegularFile(root.resolve("raw-lyrics-index.jsonl")))
        } finally {
            http.release.countDown()
            store.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun automaticSearchPublishesLocalThenRevisitsARefreshedIndex(@org.junit.jupiter.api.io.TempDir root: java.nio.file.Path) {
        val file = Files.writeString(root.resolve("raw-lyrics-index.jsonl"), INDEX)
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.from(Instant.EPOCH))
        val http = BlockingHttp(INDEX.replace("one.ttml", "two.ttml"))
        val query = TrackQuery("Song", listOf("Artist"), "Album")
        AmllIndexStore(root, http, Clock.systemUTC()).use { store ->
            try {
                val snapshots = store.automaticSnapshots(System.nanoTime() + TimeUnit.SECONDS.toNanos(5)).iterator()
                fun nextId() = snapshots.next().search(query, "Song", 5, false).single().remoteId
                assertEquals("one.ttml", nextId())
                assertTrue(http.entered.await(2, TimeUnit.SECONDS))
                http.release.countDown()
                assertEquals("two.ttml", nextId())
                assertTrue(!snapshots.hasNext())
                assertEquals(1, http.calls)
            } finally { http.release.countDown() }
        }
    }

    @Test
    fun expiringOneSearchDoesNotCancelTheSharedRefresh(@org.junit.jupiter.api.io.TempDir root: java.nio.file.Path) {
        val http = BlockingHttp(INDEX)
        AmllIndexStore(root, http, Clock.systemUTC()).use { store ->
            try {
                assertTrue(store.automaticSnapshots(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100)).none())
                assertTrue(http.entered.await(2, TimeUnit.SECONDS))
                http.release.countDown()
                assertTrue(store.automaticSnapshots(System.nanoTime() + TimeUnit.SECONDS.toNanos(3)).any { !it.isEmpty })
                assertEquals(1, http.calls)
            } finally { http.release.countDown() }
        }
    }

    private fun awaitResult(store: AmllIndexStore, query: TrackQuery): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < deadline) {
            if (store.search(query, "Song", 10).isNotEmpty()) return true
            Thread.sleep(20)
        }
        return false
    }

    private class BlockingHttp(private val content: String) : ProviderHttp {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile var calls = 0

        override fun get(url: String, headers: Map<String, String>): String {
            calls++
            entered.countDown()
            release.await(3, TimeUnit.SECONDS)
            return content
        }

        override fun postJson(url: String, body: String, headers: Map<String, String>): String =
            error("unexpected post")

        override fun postForm(url: String, values: Map<String, String>, headers: Map<String, String>): String =
            error("unexpected post")
    }

    private companion object {
        const val INDEX = "{\"id\":\"one\",\"metadata\":[[\"musicName\",[\"Song\"]],[\"artists\",[\"Artist\"]],[\"album\",[\"Album\"]],[\"appleMusicId\",[\"123\"]]],\"rawLyricFile\":\"one.ttml\"}\n"
    }
}
