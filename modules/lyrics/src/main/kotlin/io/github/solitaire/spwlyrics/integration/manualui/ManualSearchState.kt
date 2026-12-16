package io.github.solitaire.spwlyrics.integration.manualui

import io.github.solitaire.spwlyrics.domain.CandidateScore
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.domain.LyricsPart
import io.github.solitaire.spwlyrics.domain.LyricsPlaybackContent
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwlyrics.domain.ProviderSearchStatus
import io.github.solitaire.spwlyrics.storage.LyricsDelaySettings

internal data class ManualSearchState(
    val query: TrackQuery? = null,
    val metadataOnly: Boolean = false,
    val keywords: String = "",
    val source: LyricsSource? = null,
    val sort: CandidateColumn = CandidateColumn.PREFERENCE,
    val typeFilter: CandidateType = CandidateType.ALL,
    val candidates: List<CandidateScore> = emptyList(),
    val automatic: CandidateScore? = null,
    val applied: CandidateScore? = null,
    val appliedContent: LyricsPlaybackContent = LyricsPlaybackContent(),
    val automaticDocument: LyricsDocument? = null,
    val matchingAutomatic: Boolean = false,
    val sourceStatuses: Map<LyricsSource, ProviderSearchStatus> = ProviderSearchStatus.unchecked(),
    val selected: CandidateScore? = null,
    val document: LyricsDocument? = null,
    val lyricsMetadata: Map<String, List<String>> = emptyMap(),
    val previewMainAgent: String = "v1",
    val delayText: String = "0",
    val savedDelay: Int = 0,
    val readingTrack: Boolean = true,
    val searching: Boolean = false,
    val previewing: Boolean = false,
    val mutating: Boolean = false,
    val searched: Boolean = false,
    val status: String = "正在读取当前歌曲…",
    val error: Boolean = false,
) {
    val delayValue: Int? get() = delayText.toIntOrNull()?.takeIf {
        it in LyricsDelaySettings.MIN_MS..LyricsDelaySettings.MAX_MS
    }
    val busy: Boolean get() = readingTrack || (searching && selected == null) || previewing || mutating
    val canSearch: Boolean get() = query != null && !readingTrack && !searching && !mutating
    val canMutate: Boolean get() = query != null && !busy && !metadataOnly

    fun isAutomatic(row: CandidateScore): Boolean = automatic?.candidate?.let { sameCandidate(it, row.candidate) } == true
    fun isApplied(row: CandidateScore): Boolean = applied?.candidate?.let { sameCandidate(it, row.candidate) } == true
    val selectedIsApplied: Boolean get() = selected?.let(::isApplied) == true

    fun appliedContentIn(available: Set<LyricsPart>): LyricsPlaybackContent? =
        appliedContent.takeIf { selectedIsApplied }?.availableIn(available)
}
