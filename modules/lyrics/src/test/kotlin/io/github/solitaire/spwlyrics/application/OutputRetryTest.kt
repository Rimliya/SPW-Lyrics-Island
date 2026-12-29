package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Test

class OutputRetryTest {
    @Test fun fourAttemptsWithBoundedDelaysAndMonotonicWrap() {
        val attempts = OutputAttempts()
        var now = Long.MAX_VALUE - 2L
        for (delay in listOf(500L, 1000L, 2000L)) {
            check(attempts.ready(now))
            attempts.record(false, now)
            now += TimeUnit.MILLISECONDS.toNanos(delay)
            check(!attempts.ready(now - 1))
        }
        check(attempts.ready(now))
        attempts.record(false, now)
        check(!attempts.ready(now + TimeUnit.HOURS.toNanos(1)))
        val success = OutputAttempts()
        success.record(true, now)
        check(!success.ready(now + TimeUnit.HOURS.toNanos(1)))
    }

    @Test fun transientExternalFailureDoesNotAffectHostLyrics() {
        val query = TrackQuery("QA", listOf("A"), "", playbackUri = "urn:qa",
            playbackProvider = "test", playbackSessionId = "1", playbackTrackRevision = 1)
        val doc = LyricsDocument(LyricsSource.LOCAL, LyricsFormat.TTML,
            listOf(LyricLine(100, 500, "QA")), rawTtml = "<tt/>")
        val calls = AtomicInteger()
        val host = AtomicInteger()
        val delivered = CountDownLatch(1)
        val receiver = object : NativeTtmlReceiver {
            override fun state() = 1L
            override fun submit(query: TrackQuery, rawTtml: String, offsetMs: Long): Boolean {
                host.incrementAndGet()
                return true
            }
            override fun selectDocument(query: TrackQuery, document: LyricsDocument?, offsetMs: Int): Boolean {
                if (calls.incrementAndGet() == 1) throw IllegalStateException("temporary test failure")
                delivered.countDown()
                return true
            }
            override fun clear(query: TrackQuery) {}
        }
        LyricsOutputRouter(receiver, { true }, { host.incrementAndGet() }).use { output ->
            output.offer(query, doc, 0)
            check(delivered.await(4, TimeUnit.SECONDS))
            check(calls.get() == 2 && host.get() == 0)
        }
    }
}
