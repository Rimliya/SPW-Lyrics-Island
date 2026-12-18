package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.*
import io.github.solitaire.spwlyrics.integration.recordingIds
import io.github.solitaire.spwlyrics.provider.*
import kotlin.test.*

class RecordingMatchTest {
    @Test fun externalRecording() {
        val id = "0123456789ABCDEFGHIJKL"
        check(recordingIds(null).isEmpty())
        check(recordingIds(arrayOf<Any>("serviceId=", "bad name=x", 123)).isEmpty())
        check(recordingIds(arrayOf("serviceId=x", "SERVICEID=y")).isEmpty())
        val query = TrackQuery("Track", listOf("Singer", "Band"), "", durationMs = 190000,
            externalIds = recordingIds(arrayOf("serviceId=$id")))
        val index = AmllSearchIndex(listOf(AmllRecord("entry", listOf("Track"), listOf("歌手", "乐队"),
            emptyList(), mapOf("serviceId" to listOf("other", id)), null)))
        check(index.search(query, "unrelated", 5, manual = true).isEmpty())
        val match = index.search(query, "unrelated", 5, manual = false).single()
        fun accepts(candidate: io.github.solitaire.spwlyrics.domain.LyricsCandidate) =
            MatchEngine.decide(query, listOf(candidate), PreferredSourceMatchPolicy::accepts).winner != null
        check(accepts(match))
        check(!accepts(match.copy(externalIds = mapOf("serviceId" to id.lowercase()))))
        check(!accepts(match.copy(title = "Track (Live)")))
        check(!accepts(match.copy(durationMs = 210000)))
    }

    @Test fun lateIdsBypassNegativeSearchCache() {
        val query = TrackQuery("Title", listOf("Artist"), "", playbackUri = "urn:1")
        val cache = ProviderSearchCache()
        val provider = object : LyricsProvider {
            override val source = LyricsSource.AMLL
            override fun search(query: TrackQuery, keywords: String, limit: Int) =
                query.externalIds.values.map { LyricsCandidate(source, it, query.title, query.artists) }
            override fun fetch(candidate: LyricsCandidate) = null
        }
        fun lookup(q: TrackQuery) = cache.getOrLoad(provider, q, "Title", 10).map { it.remoteId }
        assertEquals(emptyList(), lookup(query))
        assertEquals(listOf("abc"), lookup(query.copy(externalIds = mapOf("service" to "abc"))))
        assertEquals(listOf("ABC"), lookup(query.copy(externalIds = mapOf("service" to "ABC"))))
    }
}
