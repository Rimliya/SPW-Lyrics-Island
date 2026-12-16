package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.provider.LyricsProvider
import java.util.LinkedHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal data class ManualCandidateRequest(
    val provider: LyricsProvider,
    val candidate: LyricsCandidate,
)

/** Resolves manual-search quality from parsed lyrics and reuses the downloaded document for preview/apply. */
internal class ManualCandidateInspector(
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    val maxParallelism: Int = DEFAULT_PARALLELISM,
    private val maxCachedDocuments: Int = DEFAULT_CACHE_SIZE,
) {
    private val documents = object : LinkedHashMap<String, LyricsDocument>(maxCachedDocuments, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsDocument>?): Boolean =
            size > maxCachedDocuments
    }

    private val inFlight = ConcurrentHashMap<String, CompletableFuture<LyricsDocument?>>()

    fun inspect(requests: List<ManualCandidateRequest>, deadlineNanos: Long): List<LyricsCandidate> {
        if (requests.isEmpty() || System.nanoTime() >= deadlineNanos) return emptyList()
        val documentsByIndex = ProviderTaskPool(minOf(maxParallelism, requests.size)).use { pool ->
            val tasks = requests.map { request -> { cached(request.candidate) ?: fetch(request) } }
            pool.collect(tasks, minOf(deadlineNanos, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)))
                .associate { it.index to it.value }
        }
        return requests.mapIndexed { index, request ->
            request.candidate.copy(qualityHint = documentsByIndex[index]?.quality)
        }
    }

    @Synchronized
    fun cached(candidate: LyricsCandidate): LyricsDocument? = documents[cacheKey(candidate)]

    /** Foreground preview can join an inspection already fetching the same song. */
    fun fetch(request: ManualCandidateRequest): LyricsDocument? {
        val key = cacheKey(request.candidate)
        cached(request.candidate)?.let { return it }
        val future = CompletableFuture<LyricsDocument?>()
        val pending = inFlight.putIfAbsent(key, future)
        if (pending != null) return pending.get(timeoutMillis, TimeUnit.MILLISECONDS)
        try {
            if (Thread.currentThread().isInterrupted) return null
            val result = cached(request.candidate) ?: runCatching { request.provider.fetch(request.candidate) }
                .getOrNull()?.takeIf { it.lines.isNotEmpty() && !Thread.currentThread().isInterrupted }
                ?.also { cache(request.candidate, it) }
            future.complete(result)
            return result
        } finally {
            future.complete(null)
            inFlight.remove(key, future)
        }
    }

    @Synchronized
    fun cache(candidate: LyricsCandidate, document: LyricsDocument) {
        documents[cacheKey(candidate)] = document
    }

    private fun cacheKey(candidate: LyricsCandidate): String = "${candidate.source.name}:${candidate.remoteId}"

    private companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 7_000L
        const val DEFAULT_PARALLELISM = 4
        const val DEFAULT_CACHE_SIZE = 64
    }
}
