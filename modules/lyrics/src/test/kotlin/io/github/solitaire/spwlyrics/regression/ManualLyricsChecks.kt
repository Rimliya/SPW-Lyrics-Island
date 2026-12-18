package io.github.solitaire.spwlyrics.regression

import io.github.solitaire.spwlyrics.application.AutomaticReplacementPolicy
import io.github.solitaire.spwlyrics.application.LyricsOutputRouter
import io.github.solitaire.spwlyrics.application.NativeTtmlReceiver
import io.github.solitaire.spwlyrics.domain.LyricWord
import io.github.solitaire.spwlyrics.application.LyricsLoadCoordinator
import io.github.solitaire.spwlyrics.application.LyricsLoadPhase
import io.github.solitaire.spwlyrics.application.LyricsRefreshBridge
import io.github.solitaire.spwlyrics.application.LyricsResolver
import io.github.solitaire.spwlyrics.application.ResolvedLyrics
import io.github.solitaire.spwlyrics.codec.SpwLyricsEncoder
import io.github.solitaire.spwlyrics.codec.TtmlCodec
import io.github.solitaire.spwlyrics.codec.selectParts
import io.github.solitaire.spwlyrics.domain.LyricLine
import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsContentMode
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.domain.LyricsFormat
import io.github.solitaire.spwlyrics.domain.LyricsPart
import io.github.solitaire.spwlyrics.domain.LyricsPlaybackContent
import io.github.solitaire.spwlyrics.domain.LyricsPreferences
import io.github.solitaire.spwlyrics.domain.LyricsQuality
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwlyrics.provider.LyricsProvider
import io.github.solitaire.spwlyrics.storage.CachedLyrics
import io.github.solitaire.spwlyrics.storage.LyricsCache
import io.github.solitaire.spwlyrics.storage.ManualOverride
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json

internal object ManualLyricsChecks {
    private val source = LyricsSource.AMLL
    private val query = TrackQuery("Test song", listOf("Artist"), "Album", path = "/test/song.flac")
    private val candidate = LyricsCandidate(source, "1", query.title, query.artists)
    private val refresh = object : LyricsRefreshBridge {
        override fun reloadCurrentLyrics() = true
    }
    private val romanOnly = setOf(LyricsPart.ROMANIZATION)
    private val originalAndRoman = romanOnly + LyricsPart.ORIGINAL
    private val codec = TtmlCodec()
    private val original = codec.parse("""
        <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"
          xmlns:itunes="http://music.apple.com/lyric-ttml-internal" xmlns:test="urn:test">
          <head><metadata><test:marker value="preserve"/>
            <itunes:translations><itunes:translation><itunes:text for="L1">Linked translation</itunes:text>
            </itunes:translation></itunes:translations>
          </metadata></head>
          <body><div>
            <p itunes:key="L1" begin="1s" end="3s"><span begin="1s" end="2s">Original</span><span ttm:role="x-roman">Romanized</span></p>
            <p begin="1s" end="3s" ttm:role="x-translation">Standalone translation</p>
            <p begin="3s" end="4s">Untranslated</p>
          </div></body>
        </tt>
    """.trimIndent(), source)

    fun run() {
        togetherUsesPlaybackSplWithNativeTtml()
        projectionPreservesTtml()
        playbackEncodesSeparateSecondaryLines()
        automaticContentChangesReuseFullCache()
        manualSelectionSurvivesRefetch()
    }

    private fun playbackEncodesSeparateSecondaryLines() {
        val row = LyricLine(text = "Original", translation = "Translation\n\nMore translation", romanization = "Romanized")
        val plain = LyricsDocument(source, LyricsFormat.PLAIN, listOf(row))
        check(SpwLyricsEncoder.encode(plain) == "Original\nTranslation\nMore translation\nRomanized")

        val timed = LyricsDocument(source, LyricsFormat.LRC, listOf(row.copy(startMs = 1_000L, endMs = 3_000L)))
        check(SpwLyricsEncoder.encode(timed, delayMs = 250).lines() == listOf(
            "[00:01.250]Original[00:03.250]",
            "[00:01.250]Translation",
            "[00:01.250]More translation",
            "[00:01.250]Romanized",
        ))
    }

    private fun togetherUsesPlaybackSplWithNativeTtml() {
        val song = query.copy(trackId = "41")
        val document = LyricsDocument(source, LyricsFormat.TTML, listOf(
            LyricLine(1000, 3000, "一二", listOf(LyricWord(1000, 1400, "一"), LyricWord(2000, 3000, "二")),
                translation = "one two", romanization = "yi er"),
            LyricLine(4000, 5000, "结束"),
        ), rawTtml = "<tt/>", romanizationFirst = true)
        val worker = Executors.newSingleThreadScheduledExecutor()
        var submitted: Pair<String, Long>? = null
        val native = object : NativeTtmlReceiver {
            override fun state() = this
            override fun submit(query: TrackQuery, rawTtml: String, offsetMs: Long): Boolean {
                submitted = rawTtml to offsetMs
                return true
            }
            override fun clear(query: TrackQuery) {}
        }
        LyricsOutputRouter(native, isCurrent = { true }, refresh = {}, worker = worker).use { output ->
            // An asynchronous result reaches the native renderer before SPW reloads its document.
            output.offer(song, document, 250)
            worker.submit {}.get(5, TimeUnit.SECONDS)
            check(submitted == ("<tt/>" to 250L))
            val spl = output.render(song, document, 250)
            check(spl == """
                [00:01.250]<00:01.250>一<00:01.650><00:02.250>二[00:03.250]
                [00:01.250]yi er
                [00:01.250]one two
                [00:04.250]结束[00:05.250]
            """.trimIndent())
            val selected = document.selectParts(originalAndRoman)
            check(output.render(song, selected, 0) == """
                [00:01.000]<00:01.000>一<00:01.400><00:02.000>二[00:03.000]
                [00:01.000]yi er
                [00:04.000]结束[00:05.000]
            """.trimIndent())
            val next = song.copy(trackId = "42", path = "/test/next.flac")
            output.followHost(next)
            check(output.render(next, LyricsDocument(source, LyricsFormat.PLAIN, listOf(LyricLine(text = "纯音乐"))), 0) == "")
        }
    }

    private fun projectionPreservesTtml() {
        check(original.selectParts(LyricsPart.ALL) === original)
        val kept = original.selectParts(originalAndRoman)
        val xml = checkNotNull(kept.rawTtml)
        check("preserve" in xml && "itunes:key" in xml)
        check("Linked translation" !in xml && "Standalone translation" !in xml)
        val restored = codec.parse(xml, source).lines.first()
        check(restored.text == "Original" && restored.words.single().startMs == 1_000L)
        check(restored.translation == null && restored.romanization == "Romanized")
        val lyricsOnly = original.selectParts(setOf(LyricsPart.ORIGINAL))
        check("Romanized" !in checkNotNull(lyricsOnly.rawTtml))

        val promoted = original.selectParts(romanOnly)
        val row = codec.parse(checkNotNull(promoted.rawTtml), source).lines.single()
        check(row.text == "Romanized" && row.startMs == 1_000L && row.endMs == 3_000L && row.words.isEmpty())

        val plain = LyricsDocument(source, LyricsFormat.PLAIN, listOf(LyricLine(text = "Original", romanization = "Romanized")))
        check(SpwLyricsEncoder.encode(plain.selectParts(originalAndRoman)) == "Original\nRomanized")
    }

    private fun automaticContentChangesReuseFullCache() {
        val cache = MemoryCache()
        val preferences = LyricsPreferences(qualities = listOf(LyricsQuality.LINE_SYNCED), sources = listOf(source))
        val resolver = LyricsResolver(emptyList(), preferences = { preferences })
        val row = LyricLine(startMs = 1_000L, endMs = 3_000L, text = "Original", translation = "Translation", romanization = "Romanized")
        val full = LyricsDocument(source, LyricsFormat.LRC, listOf(row, row.copy(startMs = 4_000L, endMs = 5_000L,
            text = "No secondary text", translation = null, romanization = null)))
        cache.putLyrics(query, resolver.toCache(ResolvedLyrics(candidate, full, resolver.selectionKey(),
            io.github.solitaire.spwlyrics.storage.LyricsCacheValidation.current(null,
                io.github.solitaire.spwlyrics.domain.LyricsSimilarity.Level.STANDARD))))
        var mode = LyricsContentMode.DEFAULT
        var refreshes = 0
        val bridge = object : LyricsRefreshBridge {
            override fun reloadCurrentLyrics(): Boolean {
                refreshes++
                return true
            }
        }

        LyricsLoadCoordinator(cache, resolver, bridge, defaultContentMode = { mode }).use { coordinator ->
            fun render() = coordinator.onLoad(query, LyricsLoadPhase.BEFORE_LOCAL, AutomaticReplacementPolicy.ALWAYS)
            val expected = mapOf(
                "romanization_translation" to listOf("Romanized", "Translation"),
                "translation_romanization" to listOf("Translation", "Romanized"),
                "translation" to listOf("Translation"),
                "romanization" to listOf("Romanized"),
                "original" to emptyList(),
            )
            check(LyricsContentMode.fromConfigValue("unknown") == LyricsContentMode.TRANSLATION_ROMANIZATION)
            for ((value, secondary) in expected) {
                mode = LyricsContentMode.fromConfigValue(value)
                val lines = checkNotNull(render()).lines()
                check(lines == listOf("[00:01.000]Original[00:03.000]") +
                    secondary.map { "[00:01.000]$it" } + "[00:04.000]No secondary text[00:05.000]")
            }
            coordinator.contentChanged()
            check(refreshes == 1)
            check(cache.getLyrics(query)?.document == full)
            check(coordinator.previewAutomatic(query)?.document == full)
        }
    }

    private fun manualSelectionSurvivesRefetch() {
        val cache = MemoryCache()
        val provider = object : LyricsProvider {
            override val source = ManualLyricsChecks.source
            override fun search(query: TrackQuery, keywords: String, limit: Int) = listOf(candidate)
            override fun fetch(candidate: LyricsCandidate) = original
        }
        val policy = AutomaticReplacementPolicy.MANUAL_ONLY
        val phase = LyricsLoadPhase.BEFORE_LOCAL

        LyricsLoadCoordinator(cache, LyricsResolver(listOf(provider)), refresh).use { coordinator ->
            coordinator.onLoad(query, phase, policy)
            check(coordinator.applyManual(query, candidate, LyricsPlaybackContent(romanOnly)))
            val rendered = checkNotNull(coordinator.onLoad(query, phase, policy))
            check("Romanized" in rendered && "Original" !in rendered)
            check(cache.getLyrics(query)?.document == original)
        }

        val encoded = Json.encodeToString(checkNotNull(cache.getOverride(query)))
        cache.putOverride(query, Json.decodeFromString<ManualOverride>(encoded))
        check(Json.decodeFromString<ManualOverride>("""{"local":false}""").parts == LyricsPart.ALL)
        cache.removeLyrics(query)
        val executor = Executors.newSingleThreadExecutor()
        LyricsLoadCoordinator(cache, LyricsResolver(listOf(provider)), refresh, executor = executor).use { coordinator ->
            check(coordinator.manualSelection(query)?.content?.parts == romanOnly)
            check(coordinator.onLoad(query, phase, policy) == null)
            executor.submit {}.get(5, TimeUnit.SECONDS)
            val rendered = checkNotNull(coordinator.onLoad(query, phase, policy))
            check("Romanized" in rendered && "Original" !in rendered && "translation" !in rendered)
            check(coordinator.preview(candidate)?.document == original)
            val preferred = LyricsContentMode.ROMANIZATION_TRANSLATION.content
            check(coordinator.applyManual(query, candidate, preferred))
            val all = checkNotNull(coordinator.onLoad(query, phase, policy))
            check("Original" in all && "translation" in all && "Romanized" in all)
            check(all.indexOf("Romanized") < all.indexOf("Standalone translation"))
            check(Json.decodeFromString<ManualOverride>(Json.encodeToString(checkNotNull(cache.getOverride(query)))).content == preferred)
        }
    }

    private class MemoryCache : LyricsCache {
        private var lyrics: CachedLyrics? = null
        private val overrides = mutableMapOf<String, ManualOverride>()

        override fun getLyrics(query: TrackQuery) = lyrics
        override fun putLyrics(query: TrackQuery, lyrics: CachedLyrics) { this.lyrics = lyrics }
        override fun removeLyrics(query: TrackQuery) { lyrics = null }
        override fun getOverride(query: TrackQuery) = overrides[query.key]
        override fun putOverride(query: TrackQuery, override: ManualOverride) { overrides[query.key] = override }
        override fun removeOverride(query: TrackQuery) { overrides.remove(query.key) }
    }
}

class ManualLyricsChecksTest {
    @org.junit.jupiter.api.Test fun regression() = ManualLyricsChecks.run()
}
