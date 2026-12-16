package io.github.solitaire.spwlyrics.integration.manualui

import io.github.solitaire.spwlyrics.application.ResolvedLyrics
import io.github.solitaire.spwlyrics.domain.CandidateScore
import io.github.solitaire.spwlyrics.domain.LyricsContentMode
import io.github.solitaire.spwlyrics.domain.LyricsPlaybackContent
import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwlyrics.domain.ProviderSearchStatus

/** Keeps the window independent of host APIs, cache storage, and matching rules. */
internal interface ManualSearchOperations {
    fun currentQuery(): TrackQuery?
    fun candidateSort(): String = "PREFERENCE"
    fun saveCandidateSort(value: String): Boolean = true
    fun searchSource(): String? = null
    fun saveSearchSource(value: String?): Boolean = true
    fun applied(query: TrackQuery): io.github.solitaire.spwlyrics.application.ManualLyricsSelection?
    fun defaultContent(): LyricsContentMode = LyricsContentMode.DEFAULT
    fun search(query: TrackQuery, keywords: String, source: LyricsSource?,
        onStatus: (ProviderSearchStatus) -> Unit): List<CandidateScore>
    fun searchProgressively(
        query: TrackQuery, keywords: String, source: LyricsSource?, deadline: Long,
        onStatus: (ProviderSearchStatus) -> Unit, onRows: (List<CandidateScore>) -> Unit,
    ): List<CandidateScore> = search(query, keywords, source, onStatus)
    fun inspect(rows: List<LyricsCandidate>, deadline: Long): List<LyricsCandidate> = emptyList()
    fun preview(candidate: LyricsCandidate): ResolvedLyrics?
    fun automatic(query: TrackQuery): ResolvedLyrics?
    fun apply(query: TrackQuery, candidate: LyricsCandidate, content: LyricsPlaybackContent): Boolean
    fun useLocal(query: TrackQuery): Boolean
    fun useAutomatic(query: TrackQuery): Boolean
    fun delay(query: TrackQuery): Int
    fun setDelay(query: TrackQuery, delayMs: Int): Boolean
    fun metadata(candidate: LyricsCandidate): LyricsCandidate
    fun editMetadata(query: TrackQuery, candidate: LyricsCandidate, document: LyricsDocument?, preserveDraft: Boolean)
}
