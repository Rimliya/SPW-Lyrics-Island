package io.github.solitaire.spwlyrics.regression

import io.github.solitaire.spwlyrics.application.TimingPlayback
import io.github.solitaire.spwlyrics.application.TimingAudioDecoder
import io.github.solitaire.spwlyrics.application.TimingPlaybackSnapshot
import io.github.solitaire.spwlyrics.codec.MetadataLyricsImport
import io.github.solitaire.spwlyrics.codec.LyricEditTime
import io.github.solitaire.spwlyrics.codec.MetadataLyricsExport
import io.github.solitaire.spwlyrics.codec.MetadataLyricsFormat
import io.github.solitaire.spwlyrics.codec.TimingTextFormatting
import io.github.solitaire.spwlyrics.codec.TimingWordPreparation
import io.github.solitaire.spwlyrics.codec.TtmlEditCodec
import io.github.solitaire.spwlyrics.domain.AudioMetadata
import io.github.solitaire.spwlyrics.domain.EditableLyrics
import io.github.solitaire.spwlyrics.domain.TimingCursor
import io.github.solitaire.spwlyrics.domain.TimingMark
import io.github.solitaire.spwlyrics.domain.TimingPcm
import io.github.solitaire.spwlyrics.domain.TimingSplit
import io.github.solitaire.spwlyrics.domain.TimingTextFormat
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwlyrics.integration.metadataui.MetadataEditorController
import io.github.solitaire.spwlyrics.integration.metadataui.MetadataEditorOperations
import io.github.solitaire.spwlyrics.integration.timingui.LyricsTimingController
import io.github.solitaire.spwlyrics.storage.AudioFileRevision
import io.github.solitaire.spwlyrics.storage.AudioMetadataSaved
import io.github.solitaire.spwlyrics.storage.AudioMetadataSnapshot
import io.github.solitaire.spwlyrics.storage.AudioMetadataStore
import java.awt.EventQueue
import java.nio.file.Path
import java.nio.file.attribute.FileTime

internal object TimingTextChecks {
    fun run() {
        tokenization()
        initialRanges()
        enhancedLrcResplitting()
        mixedTtmlResplitting()
        formatting()
        combinedHistory()
    }

    private fun tokenization() {
        val mixed = "it's singing, oh-oh-oh，你好！"
        val expected = mapOf(
            TimingSplit.WHITESPACE to listOf("it's", "singing,", "oh-oh-oh，你好！"),
            TimingSplit.CJK to listOf("it's", "singing,", "oh-", "oh-", "oh，", "你", "好！"),
            TimingSplit.ENGLISH_SYLLABLES to listOf("it's", "sing", "ing,", "oh-", "oh-", "oh，", "你好！"),
        )
        for ((mode, words) in expected) {
            val tokens = TimingWordPreparation.tokens(mixed, mode)
            check(tokens.joinToString("") == mixed)
            check(tokens.filter(String::isNotBlank) == words) { "$mode produced $tokens" }
        }
        check(TimingWordPreparation.tokens("it’s OK !", TimingSplit.ENGLISH_SYLLABLES) == listOf("it’s", " ", "OK !"))
        check(TimingWordPreparation.tokens("Привет你好", TimingSplit.CJK) == listOf("Привет", "你", "好"))
        val spoken = "Beautiful banana chocolate ocean rhythm poem listening queue through real"
        check(TimingWordPreparation.tokens(spoken, TimingSplit.ENGLISH_SYLLABLES).filter(String::isNotBlank) ==
            listOf("Beau", "ti", "ful", "ba", "na", "na", "choco", "late", "o", "cean", "rhy", "thm", "po", "em",
                "lis", "ten", "ing", "queue", "through", "real"))
        val source = TtmlEditCodec.openRaw(ttml("""
            <p begin="1s" end="4s">singing<br/>Oh-oh-oh<span ttm:role="x-translation">translated</span></p>
            <p begin="4s" end="7s"><span begin="5s" end="6s">beautiful</span></p>
        """))
        val prepared = TtmlEditCodec.openRaw(TimingWordPreparation.prepare(source, TimingSplit.ENGLISH_SYLLABLES).raw)
        check(prepared.lines[0].words.map { it.text } == listOf("sing", "ing", "Oh-", "oh-", "oh"))
        check(prepared.lines[0].text == "singing\nOh-oh-oh")
        check(prepared.lines[0].translation == "translated")
        check(prepared.lines[1].words.map { it.text } == listOf("beau", "ti", "ful"))
    }

    private fun initialRanges() {
        val base = TtmlEditCodec.openRaw(ttml("""
            <p begin="1s" end="4s">hello beautiful morning 00</p>
            <p begin="4s" end="5s">hello<br/>world<span ttm:role="x-translation">译文</span></p>
            <p begin="5s" end="5.002s">one two three</p>
        """))
        val result = TtmlEditCodec.openRaw(TimingWordPreparation.prepare(base, TimingSplit.ENGLISH_SYLLABLES).raw)
        val words = result.lines.first().words
        check(words.size == 8)
        words.forEachIndexed { i, word ->
            check(LyricEditTime.parse(word.start) == 1000L + 375 * i)
            check(LyricEditTime.parse(word.end) == 1000L + 375 * (i + 1))
        }
        check(result.lines[1].translation == "译文")
        // 2 ms cannot contain three non-zero millisecond intervals.
        check(result.lines.last().words.isEmpty() && result.lines.last().text == "one two three")
        check("时长不足" in TimingWordPreparation.prepare(base, TimingSplit.ENGLISH_SYLLABLES).message)
        for (line in result.lines.take(2)) {
            check(line.words.first().start == line.start && line.words.last().end == line.end)
            check(line.words.zipWithNext().all { (a, b) -> a.end == b.start })
        }
        check(TimingWordPreparation.prepare(result, TimingSplit.ENGLISH_SYLLABLES).raw == result.raw)
        val openRows = TtmlEditCodec.openRaw(ttml("""<p begin="1s">one two</p><p begin="3s">three four</p>"""))
        val filled = TtmlEditCodec.openRaw(TimingWordPreparation.prepare(openRows, TimingSplit.WHITESPACE, 6000).raw)
        check(filled.lines.flatMap { it.words }.map { LyricEditTime.parse(it.end) } == listOf(2000L, 3000L, 4500L, 6000L))
        for (mode in listOf(TimingSplit.CJK, TimingSplit.WHITESPACE)) {
            val source = TtmlEditCodec.openRaw(ttml("""<p begin="1s" end="2s">你 好 世界</p>"""))
            val line = TtmlEditCodec.openRaw(TimingWordPreparation.prepare(source, mode).raw).lines.single()
            check(line.text == "你 好 世界")
            check(line.words.size == if (mode == TimingSplit.CJK) 4 else 3)
            check(line.words.zipWithNext().all { (a, b) -> a.end == b.start && a.start != a.end })
        }
    }

    private fun enhancedLrcResplitting() {
        val raw = """
            [ti:Timing test]
            [00:44.44]I'm [00:44.63]coming [00:44.80]home [00:45.40]I'm [00:45.66]moving [00:46.33]on [00:47.50]
            [00:44.44]译文仍然保留[00:47.50]
        """.trimIndent()
        val base = TtmlEditCodec.open(checkNotNull(MetadataLyricsImport.preview(raw)))
        val original = base.lines.single()
        val english = TtmlEditCodec.openRaw(TimingWordPreparation.prepare(base, TimingSplit.ENGLISH_SYLLABLES).raw)
        val row = english.lines.single()
        check(row.words.map { it.text } == listOf("I'm", "com", "ing", "home", "I'm", "mov", "ing", "on")) {
            "Timed enhanced LRC produced ${row.words.map { it.text }}"
        }
        check(row.text == original.text && row.translation == original.translation)
        check(row.words[1].start == original.words[1].start && row.words[2].end == original.words[1].end)
        check(row.words[1].end == row.words[2].start)
        check(LyricEditTime.parse(row.words[1].end) in 44_631L..44_799L)
        check(row.words[4].start == original.words[3].start && row.words.last().end == original.words.last().end)
        val exported = MetadataLyricsExport.encode(checkNotNull(MetadataLyricsImport.preview(english.raw)), MetadataLyricsFormat.ENHANCED_LRC)
        val reloaded = checkNotNull(MetadataLyricsImport.preview(exported)).lines.single()
        check(reloaded.text == original.text && reloaded.translation == original.translation)
        check(reloaded.words.map { it.text.trimEnd() } == row.words.map { it.text })
        val whitespace = TtmlEditCodec.openRaw(TimingWordPreparation.prepare(english, TimingSplit.WHITESPACE).raw)
        check(whitespace.lines.single().words.map { it.text } == listOf("I'm", "coming", "home", "I'm", "moving", "on"))
        check(whitespace.lines.single().words[1].start == original.words[1].start)
        check(whitespace.lines.single().words[1].end == original.words[1].end)
        check(TimingWordPreparation.prepare(whitespace, TimingSplit.WHITESPACE).raw == whitespace.raw)
    }

    private fun mixedTtmlResplitting() {
        val original = TtmlEditCodec.openRaw(ttml("""
            <p begin="1s" end="6s">前 <span begin="2s" end="3s">已</span>知<![CDATA[ 后半句🧑‍🎤末尾]]><span ttm:role="x-translation">untouched</span></p>
            <p begin="6s" end="9s"><span begin="6s" end="7s" xml:id="styled" style="x">保留<span ttm:role="x-rt">ruby</span></span> 后面还有字</p>
        """))
        val expected = listOf("前 已知 后半句🧑‍🎤末尾", "保留 后面还有字")
        for (mode in listOf(TimingSplit.WHITESPACE, TimingSplit.CJK)) {
            val result = TtmlEditCodec.openRaw(TimingWordPreparation.prepare(original, mode).raw)
            check(result.lines.map { it.text } == expected)
            check(result.lines[0].words.last().text.endsWith("尾"))
            check(result.lines[0].translation == "untouched")
            check(result.lines[1].words.first().hasMarkup && "xml:id=\"styled\"" in result.raw)
            check(result.lines[1].words.last().text.endsWith("字"))
            check(checkNotNull(MetadataLyricsImport.preview(result.raw)).lines.first().text == expected.first())
        }
    }

    private fun formatting() {
        val base = TtmlEditCodec.openRaw(ttml("""
            <p begin="1s" end="4s" ttm:agent="v1"><span begin="1s" end="2s">i'</span> <span begin="2s" end="3s">m</span> abc,def!next 3.14<br/>line two<span ttm:role="x-translation">keep,this</span><span ttm:role="x-bg">oh,hey</span></p>
            <p begin="4s" end="7s" ttm:agent="v2">you,  too <span begin="5s" end="6s">café<span ttm:role="x-rt">KEEP</span></span> https://example.test/a?b=c,d</p>
        """))
        val capitals = format(base, TimingTextFormat.CAPITALIZE_LINE)
        check(capitals.lines.map { it.text } == listOf("I' m abc,def!next 3.14\nline two", "Oh,hey", "You,  too café https://example.test/a?b=c,d"))
        val english = format(capitals, TimingTextFormat.ENGLISH_PUNCTUATION)
        check(english.lines.map { it.text } == listOf("I'm abc, def! next 3.14\nline two", "Oh, hey", "You, too café https://example.test/a?b=c,d"))
        check(english.lines[0].translation == "keep,this")
        check(english.lines[0].words.map { it.start to it.end } == base.lines[0].words.map { it.start to it.end })
        check(english.lines[2].words.single().hasMarkup && "KEEP" in english.raw)
        check(TimingTextFormatting.format(english, TimingTextFormat.ENGLISH_PUNCTUATION).raw == english.raw)
        val wide = format(english, TimingTextFormat.FULLWIDTH_PUNCTUATION)
        check(wide.lines[1].text == "Oh， hey")
        check(wide.lines[0].text.startsWith("I＇m abc， def！"))
        check(format(wide, TimingTextFormat.HALFWIDTH_PUNCTUATION).lines == english.lines)
    }

    private fun combinedHistory() {
        val raw = "[00:01.000]hello\n[00:04.000]singing,oh"
        val draft = AudioMetadata(lyrics = raw)
        val path = Path.of("timing-test.mp3")
        val loaded = AudioMetadataSnapshot(path, AudioFileRevision(0, FileTime.fromMillis(0), null), draft)
        val editor = MetadataEditorController(object : AudioMetadataStore {
            override fun read(path: Path) = loaded
            override fun save(original: AudioMetadataSnapshot, edited: AudioMetadata) =
                AudioMetadataSaved(original.copy(metadata = edited))
        }, object : MetadataEditorOperations {
            override fun currentAudioPath() = path.toString()
            override fun chooseAudioFile() = null
            override fun chooseLyricsFile() = null
            override fun chooseCoverFile() = null
            override fun afterSave(snapshot: AudioMetadataSnapshot, lyricsChanged: Boolean) = Unit
            override fun openSearch(query: TrackQuery) = Unit
        })
        val timing = LyricsTimingController(editor, object : TimingPlayback {
            override fun read(expectedPath: Path) = TimingPlaybackSnapshot("test", path.toString(), 1100, 9000, false, 1f)
            override fun pauseForCalibration() = Unit
            override fun play(expectedPath: Path) = Unit
            override fun pause(expectedPath: Path) = Unit
            override fun seek(expectedPath: Path, positionMs: Long) = Unit
            override fun rate(expectedPath: Path, value: Float) = Unit
        }, decoder = object : TimingAudioDecoder {
            override fun cancel() = Unit
            override fun decode(path: Path, startMs: Long, durationMs: Long, cancelled: () -> Boolean): TimingPcm {
                check(path == loaded.path)
                return TimingPcm(startMs, 16000, FloatArray(2048))
            }
        })
        try {
            EventQueue.invokeAndWait { editor.current() }
            awaitEditor { editor.state.loaded == loaded && editor.state.structured != null && !editor.state.busy }
            EventQueue.invokeAndWait { timing.prepare(TimingSplit.ENGLISH_SYLLABLES) }
            awaitEditor { !editor.state.busy && timing.state.canUndo }
            EventQueue.invokeAndWait { check(LyricEditTime.parse(timing.state.lines.last().words.last().end) == 9000L) }
            EventQueue.invokeAndWait { timing.prepare(TimingSplit.WHITESPACE) }
            awaitEditor { !editor.state.busy && timing.state.lines[0].words.map { it.text } == listOf("hello") }
            EventQueue.invokeAndWait {
                timing.undo()
                check(timing.state.lines[0].words.map { it.text } == listOf("hel", "lo"))
                timing.undo(redoing = true)
                check(timing.state.lines[0].words.map { it.text } == listOf("hello"))
                timing.undo()
                timing.poll()
                timing.choose(TimingCursor(0, 0))
                timing.click(TimingMark.START)
                timing.format(TimingTextFormat.CAPITALIZE_LINE)
            }
            awaitEditor { !editor.state.busy && timing.state.lines[0].text == "Hello" }
            EventQueue.invokeAndWait {
                val recorded = timing.state.lines[0].words[0].start
                timing.undo()
                check(timing.state.lines[0].text == "hello" && timing.state.lines[0].words[0].start == recorded)
                timing.undo()
                check(timing.state.lines[0].words[0].start != recorded)
                timing.undo()
                check(timing.state.lines.all { it.words.isEmpty() })
                check(!timing.state.canUndo && timing.state.canRedo && editor.state.draft.lyrics == raw)
                repeat(3) { timing.undo(redoing = true) }
                check(timing.state.lines[0].text == "Hello" && timing.state.lines[0].words[0].start == recorded)
                check(!timing.state.canRedo)
                timing.spectrum.follow(path, 1100, 9000)
            }
            awaitEditor { timing.spectrum.data != null && editor.state.canSave }
            EventQueue.invokeAndWait { editor.save() }
            awaitEditor { editor.state.loaded !== loaded && !editor.state.busy && !editor.state.validating }
            EventQueue.invokeAndWait { timing.poll() }
            awaitEditor { timing.spectrum.data != null && !timing.spectrum.loading }
            EventQueue.invokeAndWait {
                timing.spectrum.retry(path, 1100, 9000)
                check(timing.spectrum.loading)
            }
            awaitEditor { timing.spectrum.data != null && !timing.spectrum.loading }
        } finally {
            EventQueue.invokeAndWait { timing.close(); editor.close() }
        }
    }

    private fun awaitEditor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000
        while (System.nanoTime() < deadline) {
            var done = false
            EventQueue.invokeAndWait { done = condition() }
            if (done) return
            Thread.sleep(10)
        }
        error("Timing editor did not reach the expected draft")
    }

    private fun format(base: EditableLyrics, format: TimingTextFormat) =
        TtmlEditCodec.openRaw(TimingTextFormatting.format(base, format).raw)

    private fun ttml(rows: String) = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><body><div>${rows.trim()}</div></body></tt>"""
}

class TimingTextChecksTest {
    @org.junit.jupiter.api.Test fun regression() = TimingTextChecks.run()
}
