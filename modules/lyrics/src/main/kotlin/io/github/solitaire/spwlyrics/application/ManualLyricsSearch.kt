package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.diagnostics.PluginLog
import io.github.solitaire.spwlyrics.domain.*
import io.github.solitaire.spwlyrics.provider.LyricsProvider
import io.github.solitaire.spwlyrics.provider.ProviderSearchFailure
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Provider search and initial quality inspection overlap within one deadline. */
internal class ManualLyricsSearch(
    private val tasks: ProviderTaskPool,
    private val inspector: ManualCandidateInspector,
    private val timeoutMillis: Long = 6_000,
    private val preferences: LyricsPreferences = LyricsPreferences(),
) {
    fun search(providers: List<LyricsProvider>, query: TrackQuery, keywords: String,
        onStatus: (ProviderSearchStatus) -> Unit): List<CandidateScore> =
        searchProgressively(providers, query, keywords, Long.MAX_VALUE, onStatus) {}

    fun searchProgressively(
        providers: List<LyricsProvider>, query: TrackQuery, keywords: String, deadlineNanos: Long,
        onStatus: (ProviderSearchStatus) -> Unit, onRows: (List<CandidateScore>) -> Unit,
    ): List<CandidateScore> {
        val deadline = minOf(deadlineNanos, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis))
        if (System.nanoTime() >= deadline) return emptyList()
        val ready = providers.filter { provider ->
            val configuration = provider.configurationStatus()
            if (configuration != null) onStatus(configuration)
            configuration == null
        }
        val accepting = ready.map { AtomicBoolean(true) }
        val latest = ready.map { AtomicReference(ProviderSearchStatus(it.source, ProviderSearchPhase.SEARCHING, "正在搜索…")) }
        latest.forEach { onStatus(it.get()) }
        val searches = ready.mapIndexed { index, provider -> {
            val report: (ProviderSearchStatus) -> Unit = { status ->
                synchronized(accepting[index]) {
                    if (accepting[index].get() && !Thread.currentThread().isInterrupted) {
                        latest[index].set(status)
                        onStatus(status)
                    }
                }
            }
            runCatching { provider.searchManual(query, keywords, 8, report) }.getOrElse { error ->
                if (error !is InterruptedException && !Thread.currentThread().isInterrupted) {
                    PluginLog.taskFailure("手动搜索异常 ${provider.source}", error)
                    report(ProviderSearchFailure.status(provider.source, error))
                }
                emptyList()
            }
        } }

        val lock = Any()
        var complete = false
        val groups = sortedMapOf<Int, List<CandidateScore>>()
        val checks = mutableListOf<Future<Unit>>()
        fun rows() = groups.values.flatten().distinctBy { it.candidate.source to it.candidate.remoteId }.sortedWith(
            Comparator<CandidateScore> { left, right ->
                preferences.compare(left.candidate.source, left.candidate.qualityHint ?: LyricsQuality.PLAIN,
                    right.candidate.source, right.candidate.qualityHint ?: LyricsQuality.PLAIN)
            }.thenByDescending(CandidateScore::score))

        ProviderTaskPool(inspector.maxParallelism).use { downloads ->
            try {
                val results = tasks.collect(searches, deadline, onProgress = { completed, _ ->
                    for ((index, candidates) in completed) {
                        val group = synchronized(lock) {
                            if (index in groups) return@synchronized null
                            val group = candidates.distinctBy { it.remoteId }.take(8).map { candidate ->
                                MatchEngine.score(query, candidate.copy(qualityHint = inspector.cached(candidate)?.quality))
                            }.sortedByDescending { it.score }
                            groups[index] = group
                            if (group.isNotEmpty()) onRows(rows())
                            group
                        } ?: continue
                        // Let the view request other visible rows. Never download an entire catalogue on open.
                        for (row in group.take(2)) {
                            val candidate = row.candidate
                            if (!candidate.source.hasLyrics || candidate.qualityHint != null) continue
                            checks += downloads.submit {
                                if (Thread.currentThread().isInterrupted || System.nanoTime() >= deadline) return@submit
                                val request = ManualCandidateRequest(ready[index], candidate)
                                val quality = inspector.fetch(request)?.quality ?: return@submit
                                synchronized(lock) {
                                    if (complete || Thread.currentThread().isInterrupted || System.nanoTime() >= deadline) return@synchronized
                                    groups[index] = groups.getValue(index).map {
                                        if (it === row) MatchEngine.score(query, candidate.copy(qualityHint = quality)) else it
                                    }
                                    onRows(rows())
                                }
                            }
                        }
                    }
                })
                val finished = results.map { it.index }.toSet()
                ready.forEachIndexed { index, provider ->
                    if (index !in finished) synchronized(accepting[index]) {
                        accepting[index].set(false)
                        if (latest[index].get().phase !in setOf(ProviderSearchPhase.NOT_CONFIGURED, ProviderSearchPhase.FAILED, ProviderSearchPhase.TIMED_OUT)) {
                            onStatus(ProviderSearchStatus(provider.source, ProviderSearchPhase.TIMED_OUT, "搜索期限内未完成，请稍后重试。"))
                        }
                    }
                }
                for (check in checks) {
                    val left = deadline - System.nanoTime()
                    if (left <= 0) break
                    try {
                        check.get(left, TimeUnit.NANOSECONDS)
                    } catch (_: TimeoutException) {
                        break
                    } catch (_: java.util.concurrent.ExecutionException) {
                        // A failed inspection leaves this row selectable for manual retry.
                    }
                }
                return synchronized(lock) { complete = true; rows() }
            } finally {
                synchronized(lock) { complete = true }
            }
        }
    }
}
