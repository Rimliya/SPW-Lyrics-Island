// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.host

import io.github.solitaire.spwisland.core.LyricLine
import io.github.solitaire.spwisland.core.Word

/** A hint may refine a matching host row, never add a missing row or revive a cleared document. */
internal class LyricsTimingHints private constructor(tracks: List<TtmlTimingReader.Row>) {
    // Two voices can sing the same syllables at the same time. Ambiguous rows retain the host data.
    private val rows = buildMap<Pair<Long, String>, TtmlTimingReader.Row?> {
        for (row in tracks) {
            val id = row.line.startMs to key(row.line.text)
            put(id, if (containsKey(id)) null else row)
        }
    }

    fun refine(line: LyricLine): LyricLine {
        val match = rows[line.startMs to key(line.text)] ?: return line
        val translation = if (match.hasTranslations) match.line.translation else line.translation
        val aligned = align(line.text, match.line.words)
        val words = if (aligned.isNotEmpty() && aligned.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
            aligned else line.words
        val end = match.line.endMs.takeIf { it > line.startMs }
        if (end == null && translation == line.translation && words == line.words) return line
        return line.copy(
            endMs = end ?: line.endMs,
            translation = translation,
            words = words,
            hasExplicitEnd = end != null || line.hasExplicitEnd,
            hasTtmlEnd = end != null || line.hasTtmlEnd,
        )
    }

    companion object {
        fun parse(text: String?): LyricsTimingHints? {
            if (text.isNullOrBlank() || text.firstOrNull { !it.isWhitespace() && it != '\uFEFF' } != '<') return null
            val rows = TtmlTimingReader.read(text.removePrefix("\uFEFF"))
            return if (rows.isNotEmpty()) LyricsTimingHints(rows) else null
        }

        fun external(lyrics: ExternalLyrics, duration: Long): List<LyricLine> {
            val hints = if (lyrics.format == "ttml") parse(lyrics.content) else null
            return ExternalSplReader.read(lyrics.spl, duration).map {
                val line = it.toLine()
                (hints?.refine(line) ?: line).shifted(lyrics.offsetMs)
            }
        }
    }

    private fun key(text: String) = text.filterNot(Char::isWhitespace)

    /** Preserve spaces between TTML spans without manufacturing extra timing cells. */
    private fun align(text: String, words: List<Word>): List<Word> {
        if (words.isEmpty()) return emptyList()
        if (words.joinToString("") { it.text } == text) return words
        var cursor = 0
        val starts = words.map { word ->
            val token = word.text.trim()
            if (token.isEmpty()) return emptyList()
            val index = text.indexOf(token, cursor)
            if (index < 0 || text.substring(cursor, index).isNotBlank()) return emptyList()
            cursor = index + token.length
            index
        }
        if (text.substring(cursor).isNotBlank()) return emptyList()
        return words.mapIndexed { index, word ->
            val from = if (index == 0) 0 else starts[index]
            word.copy(text = text.substring(from, starts.getOrNull(index + 1) ?: text.length))
        }
    }
}

internal fun ExternalLyricLine.toLine() = LyricLine(startMs, endMs, text,
    translation.takeIf(String::isNotBlank), words.map { Word(it.startMs, it.endMs, it.text) }, hasExplicitEnd)

internal fun LyricLine.shifted(offset: Long): LyricLine {
    if (offset == 0L) return this
    fun shift(value: Long) = if (offset > 0 && value > Long.MAX_VALUE - offset) Long.MAX_VALUE
        else (value + offset).coerceAtLeast(0)
    return copy(startMs = shift(startMs), endMs = shift(endMs), words = words.map {
        Word(shift(it.startMs), shift(it.endMs), it.text)
    })
}
