package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.diagnostics.PluginLog
import io.github.solitaire.spwlyrics.codec.SpwLyricsEncoder
import io.github.solitaire.spwlyrics.domain.CandidateScore
import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.domain.InstrumentalLyrics
import io.github.solitaire.spwlyrics.domain.LyricsQuality
import io.github.solitaire.spwlyrics.domain.LyricsSimilarity
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.MatchEngine
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwlyrics.domain.ProviderSearchStatus
import io.github.solitaire.spwlyrics.domain.LyricsPreferences
import io.github.solitaire.spwlyrics.provider.LyricsProvider
import io.github.solitaire.spwlyrics.provider.AmllProvider
import io.github.solitaire.spwlyrics.storage.CachedLyrics
import io.github.solitaire.spwlyrics.storage.LyricsCacheValidation
import java.time.Clock
import java.util.concurrent.TimeUnit

data class ResolvedLyrics(
    val candidate: LyricsCandidate,
    val document: LyricsDocument,
    val selectionKey: String = "",
    val validation: LyricsCacheValidation? = null,
)

internal data class FetchedLyrics(
    val candidate: LyricsCandidate,
    val document: LyricsDocument,
)

enum class ResolutionPriority { PLAYBACK, PREFETCH, BATCH }

class LyricsResolver(
    providers: List<LyricsProvider>,
    private val clock: Clock = Clock.systemUTC(),
    private val preferences: () -> LyricsPreferences = { LyricsPreferences() },
) : AutoCloseable {
    private val providers = providers.associateBy(LyricsProvider::source)
    private val manualCandidateInspector = ManualCandidateInspector()
    private val providerTasks = ProviderTaskPool(parallelism = 4)
    private val searchCache = ProviderSearchCache()
    private val precacheTasks = ProviderTaskPool(parallelism = 2)
    private val batchTasks = ProviderTaskPool(parallelism = 2)

    fun resolveAutomaticProgressively(
        query: TrackQuery,
        snapshotDeadlineNanos: Long,
        reference: LyricsDocument? = null,
        similarity: LyricsSimilarity.Level = LyricsSimilarity.Level.STANDARD,
        background: Boolean = false,
        onSnapshot: (ResolvedLyrics) -> Unit,
    ): ResolvedLyrics? = resolveAutomatic(
        query = query,
        snapshotDeadlineNanos = snapshotDeadlineNanos,
        minimumQuality = LyricsQuality.PLAIN,
        reference = reference,
        similarity = similarity,
        onSnapshot = onSnapshot,
        taskPool = if (background) precacheTasks else providerTasks,
    )

    fun resolveAutomaticFully(
        query: TrackQuery,
        reference: LyricsDocument? = null,
        similarity: LyricsSimilarity.Level = LyricsSimilarity.Level.STANDARD,
        priority: ResolutionPriority = ResolutionPriority.PLAYBACK,
        onProgress: (LyricsResolutionProgress) -> Unit = {},
    ): ResolvedLyrics? {
        val taskPool = when (priority) {
            ResolutionPriority.PLAYBACK -> providerTasks
            ResolutionPriority.PREFETCH -> precacheTasks
            ResolutionPriority.BATCH -> batchTasks
        }
        val now = System.nanoTime()
        return resolveAutomatic(
            query = query,
            snapshotDeadlineNanos = now,
            minimumQuality = LyricsQuality.PLAIN,
            reference = reference,
            similarity = similarity,
            onSnapshot = {},
            onProgress = onProgress,
            completionDeadlineNanos = now + TimeUnit.MILLISECONDS.toNanos(FULL_SEARCH_TIMEOUT_MILLIS),
            taskPool = taskPool,
        )
    }

    private fun resolveAutomatic(
        query: TrackQuery,
        snapshotDeadlineNanos: Long,
        minimumQuality: LyricsQuality,
        reference: LyricsDocument?,
        similarity: LyricsSimilarity.Level,
        onSnapshot: (ResolvedLyrics) -> Unit,
        onProgress: (LyricsResolutionProgress) -> Unit = {},
        completionDeadlineNanos: Long = Long.MAX_VALUE,
        taskPool: ProviderTaskPool = providerTasks,
    ): ResolvedLyrics? {
        if (InstrumentalLyrics.isInstrumentalTitle(query.title)) return null
        val order = preferences()
        val selected = order.sources.filter { it != LyricsSource.LOCAL && it.hasLyrics }
            .mapNotNull(providers::get)
            .filter { provider -> provider.configurationStatus() == null }
        val preparedReference = LyricsSimilarity.prepare(reference)
        val validation = LyricsCacheValidation.current(reference, similarity)
        onProgress(LyricsResolutionProgress(LyricsResolutionStage.SEARCHING, 0.04, "开始并行搜索 ${selected.size} 个歌词来源"))
        var published: FetchedLyrics? = null
        val completed = taskPool.collectProgressively<FetchedLyrics>(
            tasks = selected.map { provider ->
                { emit ->
                    resolveProvider(
                        provider,
                        query,
                        System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PROVIDER_SEARCH_BUDGET_MILLIS),
                        minimumQuality,
                        preparedReference,
                        similarity,
                        order,
                        emit,
                    )
                }
            },
            snapshotDeadlineNanos = snapshotDeadlineNanos,
            completionDeadlineNanos = minOf(completionDeadlineNanos,
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(FULL_SEARCH_TIMEOUT_MILLIS)),
            snapshotWhen = { results, _ -> results.isNotEmpty() },
            stopWhen = { results, pending -> unbeatable(results, pending, selected, order) },
            onProgress = { results, pending ->
                val finished = selected.size - pending.size
                val pendingNames = pending.joinToString("、") { selected[it].source.displayName }
                val waiting = pendingNames.takeIf(String::isNotBlank)?.let { "；等待：$it" }.orEmpty()
                val best = LyricsSelectionPolicy.select(results.map(IndexedValue<FetchedLyrics>::value), order)
                val detail = best?.let {
                    "已检查 $finished/${selected.size} 个来源，当前最佳：${it.candidate.source.displayName}$waiting"
                } ?: "已检查 $finished/${selected.size} 个来源$waiting"
                onProgress(
                    LyricsResolutionProgress(
                        LyricsResolutionStage.SEARCHING,
                        0.04 + 0.66 * finished / selected.size.coerceAtLeast(1),
                        detail,
                    ),
                )
            },
        ) { snapshot ->
            val next = LyricsSelectionPolicy.select(snapshot.map { it.value }, order)
            if (next != null && next !== published) {
                published = next
                resolved(next)?.copy(selectionKey = order.key, validation = validation)?.let(onSnapshot)
            }
        }
        val resolved = selectResolved(completed, order)?.copy(validation = validation)
        onProgress(
            LyricsResolutionProgress(
                LyricsResolutionStage.SELECTING,
                0.76,
                resolved?.let { "已选定 ${it.document.source.displayName}，正在检查翻译" } ?: "没有找到可靠歌词",
            ),
        )
        return resolved
    }

    fun searchManual(query: TrackQuery, keywords: String, source: LyricsSource?,
        onStatus: (ProviderSearchStatus) -> Unit = {}): List<CandidateScore> =
        searchManualProgressively(query, keywords, source, Long.MAX_VALUE, onStatus) {}

    internal fun searchManualProgressively(
        query: TrackQuery, keywords: String, source: LyricsSource?, deadline: Long,
        onStatus: (ProviderSearchStatus) -> Unit, onRows: (List<CandidateScore>) -> Unit,
    ): List<CandidateScore> {
        val selected = if (source == null) {
            preferences().sources.filter { it != LyricsSource.LOCAL }.mapNotNull(providers::get)
        } else {
            listOfNotNull(providers[source])
        }
        return ManualLyricsSearch(providerTasks, manualCandidateInspector, preferences = preferences())
            .searchProgressively(selected, query, keywords, deadline, onStatus, onRows)
    }

    internal fun inspectManual(rows: List<LyricsCandidate>, deadline: Long): List<LyricsCandidate> =
        manualCandidateInspector.inspect(rows.mapNotNull { row ->
            providers[row.source]?.let { ManualCandidateRequest(it, row) }
        }, deadline)

    fun fetchManual(candidate: LyricsCandidate): ResolvedLyrics? = providers[candidate.source]?.let { provider ->
        val document = manualCandidateInspector.fetch(ManualCandidateRequest(provider, candidate)) ?: return@let null
        resolved(FetchedLyrics(candidate, document))
    }

    /** Reuses the resolved automatic document for manual preview and apply. */
    fun rememberManual(resolved: ResolvedLyrics) {
        manualCandidateInspector.cache(resolved.candidate, resolved.document)
    }

    fun toCache(resolved: ResolvedLyrics): CachedLyrics = CachedLyrics(
        document = resolved.document,
        encoded = SpwLyricsEncoder.encode(resolved.document),
        savedAtEpochMs = clock.millis(),
        selectionKey = resolved.selectionKey,
        candidate = resolved.candidate.copy(qualityHint = resolved.document.quality),
        validation = resolved.validation,
    )

    /** Old entries are rechecked once; manual selections bypass this automatic policy. */
    internal fun revalidateCached(cached: CachedLyrics, reference: LyricsDocument?, similarity: LyricsSimilarity.Level): CachedLyrics? {
        if (cached.selectionKey != selectionKey()) return null
        val current = LyricsCacheValidation.current(reference, similarity)
        if (cached.validation == current) return cached
        if (!LyricsSimilarity.accepts(reference, cached.document, similarity)) return null
        return cached.copy(validation = current)
    }

    private fun search(provider: LyricsProvider, query: TrackQuery, keywords: String): List<LyricsCandidate> =
        searchCache.getOrLoad(provider, query, keywords, AUTOMATIC_RESULTS_PER_SOURCE)

    internal fun searchMetrics(): ProviderSearchCache.Snapshot = searchCache.snapshot()

    private fun resolved(fetched: FetchedLyrics): ResolvedLyrics? =
        fetched.document.takeIf { it.lines.any { line -> line.text.isNotBlank() } }
            ?.let { ResolvedLyrics(fetched.candidate, it) }

    fun selectionPreferences(): LyricsPreferences = preferences()
    fun metadata(candidate: LyricsCandidate): LyricsCandidate = providers[candidate.source]?.metadata(candidate) ?: candidate
    fun selectionKey(): String = preferences().key
    fun canReplace(current: LyricsDocument, replacement: LyricsDocument): Boolean = LyricsSelectionPolicy.canReplace(current, replacement, preferences())
    fun shouldUpgrade(document: LyricsDocument): Boolean = preferences().canImprove(document)

    private fun selectResolved(completed: List<IndexedValue<FetchedLyrics>>, order: LyricsPreferences): ResolvedLyrics? =
        LyricsSelectionPolicy.select(completed.map(IndexedValue<FetchedLyrics>::value), order)?.let(::resolved)?.copy(selectionKey = order.key)

    private fun unbeatable(
        completed: List<IndexedValue<FetchedLyrics>>,
        pending: Set<Int>,
        selected: List<LyricsProvider>,
        order: LyricsPreferences,
    ): Boolean {
        val best = LyricsSelectionPolicy.select(completed.map { it.value }, order) ?: return false
        return pending.none { order.compare(selected[it].source, order.qualities.first(), best.candidate.source, best.document.quality) < 0 }
    }

    private fun resolveProvider(
        provider: LyricsProvider,
        query: TrackQuery,
        deadlineNanos: Long,
        minimumQuality: LyricsQuality,
        reference: LyricsSimilarity.Reference?,
        similarity: LyricsSimilarity.Level,
        order: LyricsPreferences,
        emit: (FetchedLyrics) -> Unit,
    ) {
        fun active() = System.nanoTime() < deadlineNanos && !Thread.currentThread().isInterrupted
        val indexed = provider is AmllProvider
        val batches = if (provider is AmllProvider) {
            provider.automaticBatches(query, AUTOMATIC_RESULTS_PER_SOURCE, deadlineNanos)
        } else {
            provider.automaticSearchQueries(query).asSequence().takeWhile { active() }
                .map { search(provider, query, it) }
        }
        val candidates = linkedMapOf<String, LyricsCandidate>()
        for (batch in batches) {
            if (!active()) return
            if (indexed) candidates.clear()
            batch.forEach { candidates.putIfAbsent(it.remoteId, it) }
            val decision = MatchEngine.decide(query, candidates.values.toList(), PreferredSourceMatchPolicy::accepts)
            val alternatives = MatchEngine.alternatives(decision, PreferredSourceMatchPolicy::accepts)
            for (candidate in alternatives.take(MAX_FETCHES_PER_BATCH)) {
                if (!active()) return
                val document = fetchDocument(provider, candidate)
                    ?.takeIf { it.quality.rank >= minimumQuality.rank && it.quality in order.qualities }
                    ?.takeIf { it.lines.any { line -> line.text.isNotBlank() } }
                    ?.takeIf { LyricsSimilarity.accepts(reference, it, similarity) } ?: continue
                if (!active()) return
                emit(FetchedLyrics(candidate, document))
                if (document.quality == order.qualities.first()) return
            }
            if (!indexed && alternatives.isNotEmpty()) return
        }
    }

    override fun close() {
        searchCache.clear()
        providerTasks.close()
        precacheTasks.close()
        batchTasks.close()
        providers.values.filterIsInstance<AutoCloseable>().forEach { provider -> runCatching { provider.close() } }
    }

    private fun fetchDocument(provider: LyricsProvider, candidate: LyricsCandidate): LyricsDocument? =
        runCatching { provider.fetch(candidate) }
            .onFailure { PluginLog.taskFailure("获取歌词异常 ${provider.source}", it) }
            .onSuccess { PluginLog.detail { "获取歌词 ${provider.source} 行数=${it?.lines?.size ?: 0}" } }
            .getOrNull()?.takeIf { it.lines.isNotEmpty() }

    private companion object {
        const val MAX_FETCHES_PER_BATCH = 3
        const val AUTOMATIC_RESULTS_PER_SOURCE = 20
        const val PROVIDER_SEARCH_BUDGET_MILLIS = 12_000L
        const val FULL_SEARCH_TIMEOUT_MILLIS = 20_000L
    }
}
