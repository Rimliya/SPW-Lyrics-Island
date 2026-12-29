package io.github.solitaire.spwlyrics.codec

import io.github.solitaire.spwlyrics.domain.LyricLine
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.integration.LocalTtmlLyricsLoader
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class NativeTtmlTest {
    private val raw = """<tt xmlns="http://www.w3.org/ns/ttml"><head><metadata><title>QA</title></metadata></head>
        <body dur="5s"><div><p begin="1s" end="3s"><span begin="1000ms" end="1.5s">A</span> <span begin="00:02.000" end="3s">B</span></p>
        </div></body></tt>"""
    private val codec = TtmlCodec()
    private val document = codec.parse(raw, LyricsSource.LOCAL)

    @Test fun preservesRawForTheNativeHostAndKeepsSplForLegacyPlayback() {
        check(SpwLyricsEncoder.playbackText(document, 0, 5000, "fallback", true) == raw)
        check(SpwLyricsEncoder.playbackText(document, 0, 5000, "fallback", false) == "fallback")
        check(SpwLyricsEncoder.playbackText(document, 100, 5000, "stale", false).startsWith("[00:01.100]"))
        val instrumental = document.copy(lines = listOf(LyricLine(text = "纯音乐，请欣赏")))
        check(SpwLyricsEncoder.playbackText(instrumental, 0, 5000, null, true).isEmpty())
        check(SpwLyricsEncoder.playbackText(document.copy(lines = emptyList()), 0, 5000, null, true).isEmpty())
    }

    @Test fun shiftsOnlyThePlaybackCopyAndKeepsDurationAndMetadata() {
        for (delay in listOf(250, -1200)) {
            val result = SpwLyricsEncoder.playbackText(document, delay, 5000, null, true)
            check("dur=\"5s\"" in result && ">QA<" in result)
            val row = codec.parse(result, LyricsSource.LOCAL).lines.single()
            check(row.startMs == maxOf(0L, 1000L + delay) && row.endMs == 3000L + delay)
            check(row.words.map { it.startMs } == listOf(maxOf(0L, 1000L + delay), 2000L + delay))
            check(row.words.map { it.endMs } == listOf(1500L + delay, 3000L + delay))
        }
        check(document.rawTtml == raw && document.lines.single().words.first().startMs == 1000L)
        check(codec.parse("\uFEFF$raw", LyricsSource.LOCAL).lines == document.lines)
        val invalid = document.copy(rawTtml = "<broken")
        check(SpwLyricsEncoder.playbackText(invalid, 100, 5000, null, true).startsWith("[00:01.100]"))
    }

    @Test fun respectsHostOrderWhenSourcesCompeteAndInvalidatesOnSidecarChanges(@TempDir dir: Path) {
        val file = Files.writeString(dir.resolve("QA.flac"), "fixture").toString()
        val ttml = dir.resolve("QA.ttml")
        val lrc = dir.resolve("QA.lrc")
        val spl = dir.resolve("QA.spl")
        val loader = LocalTtmlLyricsLoader(readEmbedded = { null }, respectHostOrder = true)
        check(loader.load(file) == null)
        Files.writeString(ttml, raw)
        check(loader.load(file)?.rawTtml == raw)
        Files.writeString(spl, "[00:01.00]C")
        check(loader.load(file) == null && loader.loadReference(file) == null)
        Files.delete(spl)
        Files.writeString(lrc, "[00:01.00]D")
        check(loader.load(file) == null)
        Files.delete(lrc)
        check(loader.load(file)?.rawTtml == raw)
        val selected = raw.replace(">A<", ">X<")
        val embedded = LocalTtmlLyricsLoader(readEmbedded = { selected }, respectHostOrder = true)
        check(embedded.load(file) == null && embedded.loadEmbedded(file)?.rawTtml == selected)
        Files.delete(ttml)
        check(embedded.load(file)?.rawTtml == selected)
    }
}
