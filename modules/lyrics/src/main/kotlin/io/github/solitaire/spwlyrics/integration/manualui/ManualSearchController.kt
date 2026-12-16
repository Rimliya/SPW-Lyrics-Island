package io.github.solitaire.spwlyrics.integration.manualui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.solitaire.spwlyrics.domain.CandidateScore
import io.github.solitaire.spwlyrics.domain.LyricsPart
import io.github.solitaire.spwlyrics.domain.LyricsPlaybackContent
import io.github.solitaire.spwlyrics.domain.availableParts
import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.MatchEngine
import io.github.solitaire.spwlyrics.domain.ProviderSearchStatus
import io.github.solitaire.spwlyrics.domain.ProviderSearchPhase
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwlyrics.codec.TtmlVocalParts
import io.github.solitaire.spwlyrics.codec.LyricsMetadataReader
import io.github.solitaire.spwlyrics.storage.LyricsDelaySettings
import io.github.solitaire.spwlyrics.provider.ProviderCancellation
import java.awt.EventQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Owns asynchronous requests and presentation state; domain rules stay behind operations. */
internal class ManualSearchController(private val operations: ManualSearchOperations) : AutoCloseable {
    var state by mutableStateOf(ManualSearchState(
        sort = CandidateColumn.entries.firstOrNull { it.name == operations.candidateSort() } ?: CandidateColumn.PREFERENCE,
        source = LyricsSource.entries.firstOrNull { it.name == operations.searchSource() },
    ))
        private set
    private val workers = Executors.newFixedThreadPool(3) { task ->
        Thread(task, "spw-lyrics-manual-search").apply { isDaemon = true }
    }
    @Volatile private var closed = false
    private var trackGeneration = 0
    private var searchGeneration = 0
    private var previewGeneration = 0
    private var automaticGeneration = 0
    private var automatic: Future<*>? = null
    private var searchTask: Future<*>? = null
    private var previewTask: Future<*>? = null
    private var visibleTask: Future<*>? = null
    private var inspectionDeadline = 0L
    private var viewport = emptyList<CandidateScore>()
    private val requested = mutableSetOf<Pair<LyricsSource, String>>()
    private var previewConnections: ProviderCancellation? = null

    fun searchMetadata(query: TrackQuery) {
        if (closed || state.mutating) return
        automatic?.cancel(true)
        automaticGeneration++
        trackGeneration++
        cancelSearchAndPreview()
        state = ManualSearchState(query = query, source = state.source, sort = state.sort, metadataOnly = true, readingTrack = false,
            keywords = listOf(query.title, query.artists.joinToString(" ")).filter(String::isNotBlank).joinToString(" "),
            status = "正在为编辑中的歌曲匹配在线信息与封面…")
        search()
    }

    fun refreshTrack() {
        if (closed || state.mutating || state.readingTrack && trackGeneration > 0) return
        automatic?.cancel(true)
        automaticGeneration++
        val generation = ++trackGeneration
        cancelSearchAndPreview()
        state = ManualSearchState(source = state.source, sort = state.sort)
        submit({ trackGeneration == generation }, {
            operations.currentQuery()?.let { Triple(it, operations.delay(it), operations.applied(it)) }
        }, { loaded ->
            state = state.copy(
                query = loaded?.first, keywords = loaded?.first?.title.orEmpty(),
                delayText = (loaded?.second ?: 0).toString(), savedDelay = loaded?.second ?: 0,
                applied = loaded?.third?.let { MatchEngine.score(loaded.first, it.candidate) },
                appliedContent = loaded?.third?.content ?: LyricsPlaybackContent(),
                readingTrack = false, status = if (loaded == null) "请先播放歌曲，再点击“刷新歌曲”。" else "正在搜索…",
            )
            if (loaded != null) search()
        }, { state = state.copy(readingTrack = false); reportFailure(it) })
    }

    fun keywords(value: String) {
        if (value != state.keywords) { invalidateSearch(); state = state.copy(keywords = value) }
    }
    fun source(value: LyricsSource?) {
        if (closed || value == state.source) return
        invalidateSearch()
        state = state.copy(source = value)
        runCatching { check(operations.saveSearchSource(value?.name)) { "来源已切换，但未能记住本次选择，请检查本地数据目录权限。" } }
            .onFailure(::reportFailure)
    }

    fun sort(value: CandidateColumn) {
        if (closed || value == state.sort) return
        state = state.copy(sort = value)
        runCatching { check(operations.saveCandidateSort(value.name)) { "排序已切换，但未能记住本次选择，请检查本地数据目录权限。" } }
            .onFailure(::reportFailure)
    }

    fun typeFilter(value: CandidateType) {
        if (closed || state.mutating || value == state.typeFilter) return
        if (state.selected?.let(value::matches) == false) {
            cancelPreview()
            state = state.copy(selected = null, document = null, lyricsMetadata = emptyMap(), previewing = false)
        }
        state = state.copy(typeFilter = value)
        // A user-requested filter may need rows outside the viewport to determine membership.
        if (!state.searching && System.nanoTime() >= inspectionDeadline) {
            inspectionDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(6)
            requested.clear()
        }
        inspectVisible()
    }

    private fun cancelPreview() {
        previewGeneration++
        if (previewTask?.cancel(true) == true) {
            // A blocking HTTP read may need its socket closed. Keep disconnect off the EDT.
            previewConnections?.let { Thread.startVirtualThread(it::cancel) }
        }
        previewTask = null
        previewConnections = null
    }

    private fun cancelSearchAndPreview() {
        searchGeneration++
        searchTask?.cancel(true)
        searchTask = null
        visibleTask?.cancel(true)
        visibleTask = null
        requested.clear()
        inspectionDeadline = 0L
        viewport = emptyList()
        cancelPreview()
    }

    private fun invalidateSearch() {
        cancelSearchAndPreview()
        state = state.copy(candidates = emptyList(), selected = null, document = null, lyricsMetadata = emptyMap(),
            searching = false, previewing = false, searched = false, sourceStatuses = ProviderSearchStatus.unchecked(),
            status = "搜索条件已更改，请点击搜索。", error = false)
    }
    fun delayText(value: String) {
        if (value.length <= 7 && value.matches(Regex("-?\\d*"))) state = state.copy(delayText = value)
    }

    fun stepDelay(delta: Int) {
        val value = state.delayValue ?: return invalidDelay()
        state = state.copy(delayText = (value + delta).coerceIn(LyricsDelaySettings.MIN_MS, LyricsDelaySettings.MAX_MS).toString())
    }

    fun search() {
        if (!state.canSearch) return
        val query = state.query ?: return
        val keywords = state.keywords.trim()
        if (keywords.isEmpty()) { status("请输入搜索关键词。", true); return }
        val source = state.source
        cancelSearchAndPreview()
        val generation = searchGeneration
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(6)
        inspectionDeadline = deadline
        var searchRunning = false
        var refreshPending = false
        state = state.copy(candidates = emptyList(), selected = null, document = null, lyricsMetadata = emptyMap(),
            sourceStatuses = ProviderSearchStatus.unchecked(),
            searching = true, previewing = false, searched = false, status = "正在搜索…", error = false)
        refreshAutomatic(query)
        lateinit var reportStatus: (ProviderSearchStatus) -> Unit
        fun merge(rows: List<CandidateScore>): List<CandidateScore> {
            val actual = state.candidates.associateBy { it.candidate.source to it.candidate.remoteId }
            return rows.map { row ->
                val inspected = actual[row.candidate.source to row.candidate.remoteId]
                if (row.candidate.qualityHint == null && inspected?.candidate?.qualityHint != null) inspected else row
            }
        }
        fun loadResults() {
            if (System.nanoTime() >= deadline) return
            searchRunning = true
            searchTask = submit({ searchGeneration == generation }, {
                operations.searchProgressively(query, keywords, source, deadline, reportStatus) { rows ->
                    EventQueue.invokeLater {
                        if (!closed && searchGeneration == generation && searchRunning) {
                            state = state.copy(candidates = merge(rows), searched = true)
                        }
                    }
                }
            }, { rows ->
                searchRunning = false
                // Late provider results update the list without interrupting selection or preview.
                state = state.copy(candidates = merge(rows), searching = false, searched = true,
                    status = if (state.status == "正在搜索…") "" else state.status)
                if (state.selected == null) state.applied?.takeIf(state.typeFilter::matches)?.let(::select)
                inspectVisible()
                if (refreshPending) {
                    refreshPending = false
                    loadResults()
                }
            }, { error ->
                searchRunning = false
                state = state.copy(searching = false, searched = true, sourceStatuses = state.sourceStatuses.mapValues { (_, status) ->
                    if (status.phase == ProviderSearchPhase.SEARCHING) status.copy(phase = ProviderSearchPhase.FAILED, detail = "搜索未完成，请重试。") else status
                })
                reportFailure(error)
            })
        }
        reportStatus = { update ->
            EventQueue.invokeLater {
                if (!closed && searchGeneration == generation) {
                    state = state.copy(sourceStatuses = state.sourceStatuses + (update.source to update))
                    if (update.resultsChanged) {
                        if (searchRunning) refreshPending = true else loadResults()
                    }
                }
            }
        }
        loadResults()
    }

    /** A settled viewport can request more quality labels without blocking preview or restarting search. */
    fun visible(rows: List<CandidateScore>) {
        viewport = rows
        inspectVisible()
    }

    private fun inspectVisible() {
        val deadline = inspectionDeadline
        val generation = searchGeneration
        if (closed || System.nanoTime() >= deadline || visibleTask != null) return
        val filtered = state.typeFilter in setOf(CandidateType.LINE, CandidateType.PLAIN, CandidateType.KARAOKE)
        val candidates = state.candidates.associateBy { it.candidate.source to it.candidate.remoteId }
        val visible = viewport.mapNotNull { candidates[it.candidate.source to it.candidate.remoteId] }
        val priority = if (filtered) visible + state.candidates else visible
        val pending = priority.asSequence().map { it.candidate }.filter {
            it.source.hasLyrics && it.qualityHint == null && (it.source to it.remoteId) !in requested
        }.distinctBy { it.source to it.remoteId }.take(8).toList()
        if (pending.isEmpty()) return
        requested += pending.map { it.source to it.remoteId }
        visibleTask = submit({ searchGeneration == generation }, { operations.inspect(pending, deadline) }, { checked ->
            visibleTask = null
            val hints = checked.associateBy { it.source to it.remoteId }
            state = state.copy(candidates = state.candidates.map { row ->
                val candidate = row.candidate
                val hint = hints[candidate.source to candidate.remoteId]?.qualityHint
                if (hint == null || candidate.qualityHint != null) row else row.copy(candidate = candidate.copy(qualityHint = hint))
            })
            inspectVisible()
        }, { visibleTask = null })
    }

    private fun refreshAutomatic(query: TrackQuery) {
        automatic?.cancel(true)
        val generation = ++automaticGeneration
        state = state.copy(automatic = null, automaticDocument = null, matchingAutomatic = true)
        automatic = submit({ automaticGeneration == generation }, { operations.automatic(query) }, { resolved ->
            val row = resolved?.let { MatchEngine.score(query, it.candidate.copy(qualityHint = it.document.quality)) }
            state = state.copy(automatic = row, automaticDocument = resolved?.document, matchingAutomatic = false)
        }, { state = state.copy(matchingAutomatic = false) })
    }

    fun select(row: CandidateScore) {
        if (closed || state.mutating || (!state.isAutomatic(row) && !state.isApplied(row) && state.candidates.none { sameCandidate(it.candidate, row.candidate) }) ||
            state.selected?.candidate?.let { sameCandidate(it, row.candidate) } == true && (state.previewing || state.document != null)) return
        cancelPreview()
        val generation = previewGeneration
        val connections = ProviderCancellation().also { previewConnections = it }
        val automaticDocument = state.automaticDocument.takeIf { state.isAutomatic(row) }
        state = state.copy(selected = row, document = null, lyricsMetadata = emptyMap(), previewing = true)
        previewTask = submit({ previewGeneration == generation }, {
            connections.run { automaticDocument ?: operations.preview(row.candidate)?.document }
                ?.let { Triple(it, TtmlVocalParts.mainAgent(it), LyricsMetadataReader.read(it)) }
        }, { resolved ->
            val inspected = row.copy(candidate = row.candidate.copy(qualityHint = resolved?.first?.quality))
            val visible = state.typeFilter.matches(inspected)
            state = state.copy(selected = inspected.takeIf { visible },
                candidates = state.candidates.map { if (sameCandidate(it.candidate, row.candidate)) inspected else it },
                applied = if (state.isApplied(row)) inspected else state.applied,
                document = resolved?.first?.takeIf { visible }, lyricsMetadata = resolved?.third?.takeIf { visible }.orEmpty(),
                previewMainAgent = resolved?.second ?: "v1", previewing = false,
                status = if (resolved == null && row.candidate.source.hasLyrics) "歌词读取失败，点击此项可重试，或选择其他候选。" else "",
                error = resolved == null && row.candidate.source.hasLyrics)
        }, { state = state.copy(previewing = false); reportFailure(it) })
    }

    var defaultContent by mutableStateOf(operations.defaultContent().content)
        private set

    fun reloadDefaultContent() {
        if (!closed) defaultContent = operations.defaultContent().content
    }

    fun apply(parts: Set<LyricsPart> = defaultContent.parts) {
        val query = state.query ?: return
        val selected = state.selected ?: return
        val candidate = selected.candidate
        if (!candidate.source.hasLyrics || !state.canMutate) return
        val available = state.document?.availableParts() ?: return
        val content = defaultContent.copy(parts = parts.toSet()).availableIn(available)
        if (content.parts.isEmpty() || content == state.appliedContentIn(available)) return
        mutate("歌词已应用并保存为当前歌曲的手动选择。", action = { operations.apply(query, candidate, content) }) {
            state = state.copy(applied = selected, appliedContent = content)
        }
    }

    fun useLocal() {
        val query = state.query ?: return
        mutate("已切回 SPW 本地歌词流程。", action = { operations.useLocal(query) }) {
            state = state.copy(applied = null)
        }
    }

    fun localLyricsSaved(path: String) {
        if (closed || state.query?.path != path) return
        // An earlier apply request must not restore its badge after a later file write.
        trackGeneration++
        state = state.copy(applied = null, mutating = false)
    }

    fun useAutomatic() {
        val query = state.query ?: return
        mutate("已清除手动选择，正在重新自动匹配。", action = { operations.useAutomatic(query) }) {
            state = state.copy(applied = null)
        }
    }

    fun saveDelay(reset: Boolean = false) {
        if (!state.canMutate) return
        val query = state.query ?: return
        val value = if (reset) 0 else state.delayValue ?: return invalidDelay()
        if (reset) state = state.copy(delayText = "0")
        mutate("已保存本曲延迟：$value ms；未刷新时可切歌后再切回。", {
            operations.setDelay(query, value)
        }) { state = state.copy(savedDelay = value) }
    }

    fun editMetadata() {
        if (state.busy) return
        val query = state.query ?: return
        val candidate = state.selected?.candidate ?: return
        val document = state.document
        val preserveDraft = state.metadataOnly
        val generation = searchGeneration
        state = state.copy(mutating = true, error = false, status = "正在获取在线元数据…")
        submit({ searchGeneration == generation }, { operations.metadata(candidate) }, { enriched ->
            state = state.copy(mutating = false, status = "在线元数据已读取。")
            operations.editMetadata(query, enriched, document, preserveDraft)
        }, { state = state.copy(mutating = false); reportFailure(it) })
    }

    private fun mutate(message: String, action: () -> Boolean, success: () -> Unit = {}) {
        if (!state.canMutate) return
        val generation = trackGeneration
        state = state.copy(mutating = true, error = false, status = "正在处理…")
        submit({ trackGeneration == generation }, action, { result ->
            state = state.copy(mutating = false)
            if (result) { success(); status(message) }
            else status("操作未完成：当前歌曲可能已变化，请刷新当前歌曲后重试。", true)
        }, { state = state.copy(mutating = false); reportFailure(it) })
    }

    private fun status(message: String, error: Boolean = false) { state = state.copy(status = message, error = error) }
    private fun invalidDelay() = status("请输入 -60000 到 60000 之间的整数毫秒。", true)
    private fun reportFailure(error: Throwable) = status("操作失败：${error.message ?: "未知错误"}", true)

    private fun <T> submit(current: () -> Boolean, action: () -> T, complete: (T) -> Unit, failure: (Throwable) -> Unit): Future<*>? {
        if (closed) return null
        return runCatching {
            workers.submit {
                val result = runCatching(action)
                EventQueue.invokeLater {
                    if (!closed && current()) result.onSuccess(complete).onFailure(failure)
                }
            }
        }.getOrElse {
            if (!closed && current()) failure(it)
            null
        }
    }

    // A submitted apply/save may finish after the user closes the view, as before.
    override fun close() {
        closed = true
        cancelSearchAndPreview()
        automatic?.cancel(true)
        workers.shutdown()
    }
}
