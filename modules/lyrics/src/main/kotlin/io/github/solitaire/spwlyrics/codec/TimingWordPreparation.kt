package io.github.solitaire.spwlyrics.codec

import io.github.solitaire.spwlyrics.domain.EditableLyrics
import io.github.solitaire.spwlyrics.domain.EditableLyricLine
import io.github.solitaire.spwlyrics.domain.EditableLyricWord
import io.github.solitaire.spwlyrics.domain.TimingSplit
import org.w3c.dom.Element
import org.w3c.dom.Node

internal data class TimingTextChange(val raw: String, val message: String)

/** Resegments lyric text while projecting existing times onto the new word boundaries. */
internal object TimingWordPreparation {
    private const val LATIN = "[\\p{IsLatin}&&\\p{L}]\\p{M}*+"
    private const val CJK_LETTER = "[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}\\p{IsBopomofo}]"
    private const val CJK = "$CJK_LETTER\\p{M}*+"
    private const val OTHER_LETTER = "(?!$CJK_LETTER)\\p{L}\\p{M}*+"
    private val whitespace = Regex("(?U)\\s+|\\S+")
    private val latinWord = Regex("(?:$LATIN)++(?:['’](?:$LATIN)++)*+")
    private val cjkCharacter = Regex(CJK)
    private val cjkRun = Regex("(?:$CJK)++")
    private val units = Regex("(?U)${latinWord.pattern}|(?:$CJK)++|(?:$OTHER_LETTER)++|\\d+|\\s+|\\X")
    private val punctuation = Regex("\\p{P}+")

    fun prepare(base: EditableLyrics, mode: TimingSplit, durationMs: Long? = null): TimingTextChange {
        var prepared = 0
        var estimated = 0
        var untimed = 0
        val starts = base.lines.filterNot { it.background }.groupBy { it.agent }.mapValues { (_, lines) ->
            lines.mapNotNullTo(java.util.TreeSet()) { LyricEditTime.parse(it.start) }
        }
        val raw = TtmlEditCodec.apply(base, emptyMap()) { _, targets ->
            base.lines.filter { it.text.isNotBlank() }.forEach { line ->
                val start = LyricEditTime.parse(line.start)
                val end = LyricEditTime.parse(line.end) ?: if (start != null && !line.background && line.words.isEmpty()) {
                    starts[line.agent]?.higher(start) ?: durationMs
                } else null
                if (start == null || end == null || end <= start) {
                    untimed++
                    return@forEach
                }
                when (splitLine(targets.getValue(line.id), line, mode, start, end)) {
                    SplitResult.CHANGED -> {
                        prepared++
                        if (line.words.isEmpty()) estimated++
                    }
                    SplitResult.TOO_SHORT -> untimed++
                    SplitResult.KEPT -> Unit
                }
            }
        }
        val message = buildString {
            if (prepared > 0) {
                append("已分词 $prepared 行。")
                if (estimated > 0) append("其中 $estimated 行按词数均分时间，请在写入前校准。")
            }
            if (untimed > 0) append("$untimed 行缺少时间或时长不足，已保留原文。请先手动设置行起止时间，再分词。")
            if (isEmpty()) append("歌词已符合所选分词方式，或含有需保留的标记。")
        }
        return TimingTextChange(if (prepared == 0) base.raw else raw, message)
    }

    private enum class SplitResult { CHANGED, KEPT, TOO_SHORT }

    private data class Batch(val anchor: Node?, val nodes: List<Node>, val before: List<TimingTextPiece>,
        val parts: List<String>, val start: Long, val end: Long)

    private fun splitLine(element: Element, line: EditableLyricLine, mode: TimingSplit, start: Long, end: Long): SplitResult {
        val children = (0 until element.childNodes.length).map { element.childNodes.item(it) }
        val elements = children.filterIsInstance<Element>()
        val wordsByChild = line.words.groupBy {
            elements[it.path[line.path.size]]
        }
        val nextStarts = LongArray(children.size)
        var nextStart = end
        for (index in children.indices.reversed()) {
            wordsByChild[children[index]]?.firstOrNull()?.let { nextStart = LyricEditTime.parse(it.start) ?: nextStart }
            nextStarts[index] = nextStart
        }

        var batchStart = start
        var previousEnd = start
        val batches = mutableListOf<Batch>()
        val batch = mutableListOf<Pair<Node, TimingTextPiece>>()
        fun flush(anchor: Node?, until: Long) {
            if (batch.isEmpty()) return
            val before = batch.map { it.second }
            val text = before.joinToString("") { it.text }
            if (text.isNotBlank()) {
                val parts = tokens(text, mode)
                check(parts.joinToString("") == text) { "分词结果与歌词正文不一致。" }
                batches += Batch(anchor, batch.map { it.first }, before, parts, batchStart, maxOf(batchStart, until))
            }
            batch.clear()
        }
        for ((index, child) in children.withIndex()) {
            val words = wordsByChild[child].orEmpty()
            val word = words.singleOrNull()
            when {
                child.nodeType == Node.TEXT_NODE || child.nodeType == Node.CDATA_SECTION_NODE ->
                    batch += child to TimingTextPiece(child.nodeValue)
                child is Element && word != null && child.isSimpleTimingSpan(word) ->
                    batch += child to TimingTextPiece(word.text, word.timeRange())
                else -> flush(child, nextStarts[index])
            }
            words.lastOrNull()?.let { previousEnd = LyricEditTime.parse(it.end) ?: previousEnd }
            if (batch.isEmpty()) batchStart = previousEnd
        }
        flush(null, end)
        // A line may contain several runs separated by <br/> or annotation nodes.
        // Use one clock for the whole line so each run starts where the last one ended.
        val count = batches.sumOf { it.parts.count(String::isNotBlank) }
        if (count == 0) return SplitResult.KEPT
        if (line.words.isEmpty() && end - start < count) return SplitResult.TOO_SHORT
        val initial = if (line.words.isEmpty()) TimingWordRanges.Initial(start, end, count) else null
        // Plan the entire row first. A short run after a line break must not leave a half-edited row.
        val changes = batches.mapNotNull { run ->
            val after = initial?.let { run.parts.map(it::next) }
                ?: TimingWordRanges.project(run.before, run.parts, run.start, run.end)
            if (after == run.before) return@mapNotNull null
            if (after.any { piece -> piece.times?.let { it.last <= it.first } == true }) return SplitResult.TOO_SHORT
            run to after
        }
        for ((run, after) in changes) {
            run.nodes.forEach { element.removeChild(it) }
            insertPieces(element, run.anchor, after)
        }
        return if (changes.isEmpty()) SplitResult.KEPT else SplitResult.CHANGED
    }

    private fun Element.isSimpleTimingSpan(word: EditableLyricWord): Boolean =
        localName == "span" && !word.hasMarkup && word.text == textContent &&
            (0 until attributes.length).all { attributes.item(it).nodeName in setOf("begin", "end", "dur") } &&
            (0 until childNodes.length).all { childNodes.item(it).nodeType in setOf(Node.TEXT_NODE, Node.CDATA_SECTION_NODE) }

    private fun EditableLyricWord.timeRange(): LongRange {
        val begin = checkNotNull(LyricEditTime.parse(start))
        return begin..maxOf(begin, checkNotNull(LyricEditTime.parse(end)))
    }

    private fun insertPieces(element: Element, anchor: Node?, after: List<TimingTextPiece>) {
        val xml = element.ownerDocument
        after.forEach { (value, range) ->
            val node = if (range == null) xml.createTextNode(value) else xml.createElementNS(element.namespaceURI, "span").apply {
                setAttribute("begin", LyricEditTime.format(range.first))
                setAttribute("end", LyricEditTime.format(range.last))
                textContent = value
            }
            element.insertBefore(node, anchor)
        }
    }

    fun tokens(text: String, mode: TimingSplit): List<String> {
        val result = mutableListOf<String>()
        val pattern = if (mode == TimingSplit.WHITESPACE) whitespace else units
        val parts = pattern.findAll(text).flatMap { match ->
            val value = match.value
            when {
                mode == TimingSplit.CJK && cjkRun.matches(value) -> cjkCharacter.findAll(value).map { it.value }.toList()
                mode == TimingSplit.ENGLISH_SYLLABLES && latinWord.matches(value) -> EnglishSyllables.split(value)
                else -> listOf(value)
            }.asSequence()
        }
        for (value in parts) {
            if (punctuation.matches(value)) {
                val gap = result.lastOrNull()?.takeIf { it.isBlank() && '\n' !in it && '\r' !in it }
                val target = result.lastIndex - if (gap == null) 0 else 1
                if (result.getOrNull(target)?.isNotBlank() == true) {
                    if (gap != null) result.removeLast()
                    result[target] += gap.orEmpty() + value
                    continue
                }
            }
            result += value
        }
        return result
    }
}
