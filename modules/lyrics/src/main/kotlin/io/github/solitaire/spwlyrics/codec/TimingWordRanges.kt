package io.github.solitaire.spwlyrics.codec

import kotlin.math.roundToLong

internal data class TimingTextPiece(val text: String, val times: LongRange? = null)

/** Maps a new token to the source intervals it intersects, including the gaps around timed spans. */
internal object TimingWordRanges {
    private data class Interval(val from: Int, val to: Int, val times: LongRange) {
        fun timeAt(offset: Int): Long {
            val fraction = (offset - from).toDouble() / (to - from)
            return times.first + ((times.last - times.first) * fraction).roundToLong()
        }
    }

    /** Round absolute boundaries once. Even a very short line must stay inside its source interval. */
    class Initial(private val start: Long, end: Long, private val count: Int) {
        private val duration = end - start
        init { require(count > 0 && duration >= count) }
        private var index = 0
        private var boundary = start

        fun next(text: String): TimingTextPiece {
            if (text.isBlank()) return TimingTextPiece(text)
            val from = boundary
            index++
            boundary = start + duration / count * index + (duration % count) * index / count
            return TimingTextPiece(text, from..boundary)
        }
    }

    fun project(before: List<TimingTextPiece>, parts: List<String>, start: Long, end: Long): List<TimingTextPiece> {
        val timeline = buildList {
            var offset = 0
            var previousEnd = 0
            var previousTime = start
            for ((text, range) in before) {
                val next = offset + text.length
                if (range != null && text.isNotBlank()) {
                    val from = next - text.trimStart().length
                    val to = offset + text.trimEnd().length
                    if (from > previousEnd) add(Interval(previousEnd, from, previousTime..maxOf(previousTime, range.first)))
                    add(Interval(from, to, range))
                    previousEnd = to
                    previousTime = range.last
                }
                offset = next
            }
            if (offset > previousEnd) add(Interval(previousEnd, offset, previousTime..maxOf(previousTime, end)))
        }

        var offset = 0
        var index = 0
        return parts.map { text ->
            val from = offset + text.length - text.trimStart().length
            val to = offset + text.trimEnd().length
            offset += text.length
            if (text.isBlank()) TimingTextPiece(text)
            else {
                while (timeline[index].to <= from) index++
                val begin = timeline[index].timeAt(from)
                while (timeline[index].to < to) index++
                val finish = maxOf(begin, timeline[index].timeAt(to))
                TimingTextPiece(text, begin..finish)
            }
        }
    }
}
