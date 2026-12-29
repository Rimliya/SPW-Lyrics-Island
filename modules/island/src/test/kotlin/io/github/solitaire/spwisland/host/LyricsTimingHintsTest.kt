// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.host

import io.github.solitaire.spwisland.core.LyricLine
import io.github.solitaire.spwisland.core.Word
import org.junit.jupiter.api.Test

class LyricsTimingHintsTest {
    private val host = LyricLine(1000, 3000, "A B", "host", emptyList())
    private val line = """<p i:key="L1" begin="1s" end="3s"><span begin="1000ms" end="1.5s">A</span>
        <span begin="00:02.000" end="3s">B</span><span role="x-translation" xml:lang="zh-CN">甲</span></p>"""
    private fun xml(body: String, head: String = "") =
        """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:i="http://music.apple.com/lyric-ttml-internal">
        <head><metadata>$head</metadata></head><body><div>$body</div></body></tt>"""
    private val linked = """<translation xml:lang="zh-Hans"><text for="L1">乙</text></translation>"""

    @Test fun selectsChineseTracksAndAlignsWordSpacesOnlyWhenTheRowMatches() {
        val hints = checkNotNull(LyricsTimingHints.parse("\uFEFF" + xml(line, linked)))
        val result = hints.refine(host)
        check(result.translation == "乙")
        check(result.timedWords == listOf(Word(1000, 1500, "A "), Word(2000, 3000, "B")))
        val otherTime = host.copy(startMs = 1001)
        val otherText = host.copy(text = "A C")
        check(hints.refine(otherTime) === otherTime && hints.refine(otherText) === otherText)
        val paragraph = """<p role="translation" begin="1s" xml:lang="zh-Hans">丙</p>"""
        check(LyricsTimingHints.parse(xml(line + paragraph))?.refine(host)?.translation == "丙")
        check(LyricsTimingHints.parse(xml(line))?.refine(host)?.translation == "甲")
        check(LyricsTimingHints.parse(xml(line + line))?.refine(host) === host)
        val withoutEnd = """<p begin="1s">A B<span role="x-translation">丁</span></p>"""
        check(LyricsTimingHints.parse(xml(withoutEnd))?.refine(host)?.translation == "丁")
    }

    @Test fun malformedOrExcessivelyDeepInputNeverOverridesTheHost() {
        check(LyricsTimingHints.parse("[00:01.00]A") == null)
        check(LyricsTimingHints.parse("<tt><body>") == null)
        check(LyricsTimingHints.parse(xml("<div>".repeat(65) + line + "</div>".repeat(65))) == null)
        check(LyricsTimingHints.parse("<!DOCTYPE tt>" + xml(line)) == null)
        check(LyricsTimingHints.parse(xml(line).replace("<tt ", "<other ").replace("</tt>", "</other>")) == null)
    }

    @Test fun externalOffsetsAreAppliedExactlyOnceAfterMatching() {
        val data = ExternalLyrics("ttml", xml(line, linked), "[00:01.000]A B[00:03.000]", 375, 4)
        val row = LyricsTimingHints.external(data, 5000).single()
        check(row.translation == "乙" && row.startMs == 1375L && row.endMs == 3375L)
        check(row.timedWords.map { it.startMs } == listOf(1375L, 2375L))
        check(LyricsTimingHints.external(data.copy(offsetMs = -2000), 5000).single().startMs == 0L)
        check(LyricsTimingHints.external(data.copy(offsetMs = Long.MAX_VALUE), 5000).single().endMs == Long.MAX_VALUE)
        check(LyricsTimingHints.external(data.copy(spl = ""), 5000).isEmpty())
    }
}
