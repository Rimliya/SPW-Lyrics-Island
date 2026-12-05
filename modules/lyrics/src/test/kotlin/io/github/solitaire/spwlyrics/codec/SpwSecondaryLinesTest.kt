package io.github.solitaire.spwlyrics.codec

import io.github.solitaire.spwlyrics.domain.*
import kotlin.test.Test

class SpwSecondaryLinesTest {
    @Test fun playbackEncodesSeparateSecondaryLines() {
        val row = LyricLine(text = "Original", translation = "Translation\n\nMore translation", romanization = "Romanized")
        val plain = LyricsDocument(LyricsSource.LOCAL, LyricsFormat.PLAIN, listOf(row))
        check(SpwLyricsEncoder.encode(plain) == "Original\nTranslation\nMore translation\nRomanized")

        val timed = LyricsDocument(LyricsSource.LOCAL, LyricsFormat.LRC, listOf(row.copy(startMs = 1_000L, endMs = 3_000L)))
        check(SpwLyricsEncoder.encode(timed, delayMs = 250).lines() == listOf(
            "[00:01.250]Original[00:03.250]",
            "[00:01.250]Translation",
            "[00:01.250]More translation",
            "[00:01.250]Romanized",
        ))
    }
}
