package io.github.solitaire.spwlyrics.domain

import kotlin.math.abs

data class CandidateScore(
    val candidate: LyricsCandidate,
    val score: Double,
    val titleScore: Double,
    val artistScore: Double?,
    val albumScore: Double?,
    val durationScore: Double?,
    val versionConflict: Boolean,
    val artistConflict: Boolean = false,
    val sameRecording: Boolean = false,
) {
    val passesAutomaticGate: Boolean
        get() {
            if (versionConflict || artistConflict) return false
            if (durationScore != null && durationScore < MatchEngine.MIN_DURATION) return false
            val titleAndArtist = titleScore >= MatchEngine.MIN_TITLE &&
                artistScore != null && artistScore >= MatchEngine.MIN_ARTIST &&
                score >= MatchEngine.MIN_TOTAL
            val titleAndAlbum = titleScore >= MatchEngine.STRONG_TITLE &&
                albumScore != null && albumScore >= MatchEngine.MIN_ALBUM &&
                score >= MatchEngine.MIN_TITLE_ALBUM_TOTAL
            val corroboratedFields = titleScore >= MatchEngine.RELAXED_TITLE &&
                artistScore != null && artistScore >= MatchEngine.STRONG_ARTIST &&
                albumScore != null && albumScore >= MatchEngine.STRONG_ALBUM &&
                score >= MatchEngine.MIN_TOTAL
            return titleAndArtist || titleAndAlbum || corroboratedFields
        }
}
data class MatchDecision(
    val winner: CandidateScore?,
    val ranked: List<CandidateScore>,
    val ambiguous: Boolean,
)

object MatchEngine {
    const val RELAXED_TITLE = 0.78
    const val MIN_TITLE = 0.84
    const val STRONG_TITLE = 0.90
    const val MIN_ARTIST = 0.72
    const val STRONG_ARTIST = 0.88
    const val MIN_ALBUM = 0.78
    const val STRONG_ALBUM = 0.82
    const val MIN_TOTAL = 0.80
    const val MIN_TITLE_ALBUM_TOTAL = 0.82
    const val MIN_DURATION = 0.60
    const val MIN_GAP = 0.04

    fun score(query: TrackQuery, candidate: LyricsCandidate): CandidateScore {
        val title = TextNormalizer.similarity(query.title, candidate.title)
        val (artist, artistConflict) = artistSimilarity(query, candidate)
        val album = if (query.album.isBlank() || candidate.album.isBlank()) {
            null
        } else {
            TextNormalizer.similarity(query.album, candidate.album)
        }
        val duration = durationSimilarity(query.durationMs, candidate.durationMs)

        val components = buildList {
            add(title to 0.55)
            artist?.let { add(it to 0.30) }
            album?.let { add(it to 0.10) }
            duration?.let { add(it to 0.20) }
        }
        val totalWeight = components.sumOf { it.second }
        val raw = components.sumOf { (value, weight) -> value * weight } / totalWeight

        val localVersions = TextNormalizer.versionTokens(query.title) + TextNormalizer.versionTokens(query.album)
        val remoteVersions = TextNormalizer.versionTokens(candidate.title) + TextNormalizer.versionTokens(candidate.album)
        val conflict = localVersions != remoteVersions && (localVersions.isNotEmpty() || remoteVersions.isNotEmpty())

        val sameRecording = candidate.source == LyricsSource.AMLL && query.externalIds.any { (platform, id) ->
            id.isNotBlank() && candidate.externalIds.any { (key, remote) -> key.equals(platform, true) && remote == id }
        }
        return CandidateScore(candidate, if (conflict || artistConflict) raw - 0.25 else raw, title, artist, album,
            duration, conflict, artistConflict, sameRecording)
    }

    fun decide(
        query: TrackQuery,
        candidates: List<LyricsCandidate>,
        accepts: (CandidateScore) -> Boolean = CandidateScore::passesAutomaticGate,
    ): MatchDecision {
        if (query.title.isBlank() || (query.artists.isEmpty() && query.album.isBlank())) {
            return MatchDecision(null, emptyList(), false)
        }
        val ranked = candidates.map { score(query, it) }
            .sortedWith(
                compareByDescending<CandidateScore> { it.score }
                    .thenByDescending { it.candidate.qualityHint?.rank ?: -1 }
                    .thenBy { it.candidate.remoteId },
            )
        val best = ranked.firstOrNull(accepts) ?: return MatchDecision(null, ranked, false)
        val second = ranked.firstOrNull {
            it !== best && accepts(it) && !sameMetadata(best.candidate, it.candidate)
        }
        val ambiguous = second != null && best.score - second.score < MIN_GAP
        return MatchDecision(if (ambiguous) null else best, ranked, ambiguous)
    }

    /** Retry only a compatible recording. An ambiguous decision must never become a fallback. */
    internal fun alternatives(decision: MatchDecision, accepts: (CandidateScore) -> Boolean): List<LyricsCandidate> {
        val best = decision.winner?.candidate ?: return emptyList()
        return decision.ranked.filter { score ->
            val other = score.candidate
            if (other == best) return@filter true
            if (!accepts(score) || !sameMetadata(best, other)) return@filter false
            if (best.durationMs != null && other.durationMs != null &&
                abs(best.durationMs - other.durationMs) > SAME_RECORDING_DURATION_TOLERANCE_MS) return@filter false
            val left = isrc(best)
            val right = isrc(other)
            left == null || right == null || left == right
        }.map { it.candidate }
    }

    private fun isrc(candidate: LyricsCandidate) = candidate.externalIds.entries
        .firstOrNull { it.key.equals("isrc", true) }?.value?.filter(Char::isLetterOrDigit)
        ?.takeIf(String::isNotBlank)?.uppercase()

    private class ArtistName(value: String) {
        val text = TextNormalizer.prepare(value)
        val blank = value.isBlank()

        fun similarity(other: ArtistName): Double =
            if (blank != other.blank) 0.0 else TextNormalizer.similarity(text, other.text)
    }

    private data class ArtistMatch(val score: Double?, val conflict: Boolean)

    private fun artistSimilarity(query: TrackQuery, candidate: LyricsCandidate): ArtistMatch {
        val credits = query.artists + query.albumArtists
        if (credits.isEmpty() || candidate.artists.isEmpty()) return ArtistMatch(null, false)
        val remoteArtists = candidate.artists.map(::ArtistName)
        val remoteBest = DoubleArray(remoteArtists.size)
        val checkConflict = query.artists.size >= 2 && remoteArtists.size >= 2
        val seen = HashSet<String>()
        var localSum = 0.0
        var conflict = false
        for ((index, credit) in credits.withIndex()) {
            val local = ArtistName(credit)
            // Score each compact name once. The conflict gate checks all track credits,
            // including a blank credit that normalizes like punctuation, but no album credits.
            val include = seen.add(local.text.compact)
            val checkCredit = checkConflict && index < query.artists.size && !conflict
            if (!include && !checkCredit) continue
            var localBest = 0.0
            for ((i, remote) in remoteArtists.withIndex()) {
                val score = local.similarity(remote)
                localBest = maxOf(localBest, score)
                if (include) remoteBest[i] = maxOf(remoteBest[i], score)
            }
            if (include) localSum += localBest
            if (checkCredit && localBest < MIN_ARTIST) conflict = true
        }
        val localCoverage = localSum / seen.size
        val remoteCoverage = remoteBest.average()
        val balancedCoverage = minOf(localCoverage, remoteCoverage) * 0.35 +
            maxOf(localCoverage, remoteCoverage) * 0.65
        return ArtistMatch(maxOf(remoteBest.max() * 0.85, balancedCoverage).coerceIn(0.0, 1.0), conflict)
    }

    private fun sameMetadata(left: LyricsCandidate, right: LyricsCandidate): Boolean {
        val sameTitleAndArtists = TextNormalizer.compact(left.title) == TextNormalizer.compact(right.title) &&
            left.artists.map(TextNormalizer::compact).toSet() == right.artists.map(TextNormalizer::compact).toSet()
        val sameAlbum = TextNormalizer.compact(left.album) == TextNormalizer.compact(right.album)
        val sameDuration = left.durationMs != null && right.durationMs != null &&
            abs(left.durationMs - right.durationMs) <= SAME_RECORDING_DURATION_TOLERANCE_MS
        return sameTitleAndArtists && (sameAlbum || sameDuration)
    }

    private fun durationSimilarity(local: Long?, remote: Long?): Double? {
        if (local == null || remote == null || local <= 0 || remote <= 0) return null
        return when (abs(local - remote)) {
            in 0..1_500 -> 1.0
            in 1_501..3_000 -> 0.85
            in 3_001..5_000 -> 0.60
            in 5_001..8_000 -> 0.30
            else -> 0.0
        }
    }

    private const val SAME_RECORDING_DURATION_TOLERANCE_MS = 3_000
}
