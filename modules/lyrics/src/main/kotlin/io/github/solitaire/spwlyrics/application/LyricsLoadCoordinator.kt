package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsContentMode
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.domain.LyricsSimilarity
import io.github.solitaire.spwlyrics.domain.InstrumentalLyrics
import io.github.solitaire.spwlyrics.domain.LyricsPlaybackContent
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwlyrics.domain.availableParts
import io.github.solitaire.spwlyrics.storage.CachedLyrics
import io.github.solitaire.spwlyrics.storage.LyricsCache
import io.github.solitaire.spwlyrics.storage.ManualOverride
import io.github.solitaire.spwlyrics.storage.LyricsDelaySettings
import io.github.solitaire.spwlyrics.codec.SpwLyricsEncoder
import io.github.solitaire.spwlyrics.codec.selectParts
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

interface LyricsRefreshBridge {
    fun reloadCurrentLyrics(): Boolean
}

internal data class ManualLyricsSelection(val candidate: LyricsCandidate, val content: LyricsPlaybackContent = LyricsPlaybackContent())

class LyricsLoadCoordinator(
    private val cache: LyricsCache,
    private val resolver: LyricsResolver,
    private val refreshBridge: LyricsRefreshBridge,
    private val notify: (String) -> Unit = {},
    private val executor: ExecutorService = Executors.newFixedThreadPool(4) { task ->
        Thread(task, "spw-lyrics-worker").apply { isDaemon = true }
    },
    private val delays: LyricsDelaySettings? = null,
    private val output: LyricsOutputRouter? = null,
    private val prepareQuery: (TrackQuery) -> TrackQuery = { it },
    private val referenceLyrics: ((TrackQuery) -> LyricsDocument?)? = null,
    private val defaultContentMode: () -> LyricsContentMode = { LyricsContentMode.DEFAULT },
    private val similarityLevel: () -> LyricsSimilarity.Level = { LyricsSimilarity.Level.STANDARD },
) : AutoCloseable {
    private val refreshRetrier = LyricsRefreshRetrier(refreshBridge, notify)
    private val current = AtomicReference<TrackQuery?>()
    private val localLyrics = AtomicReference<Pair<String, LyricsDocument>?>()
    private val tasks = LyricsResolutionTasks(executor)
    private val qualityUpgradeAttempts = BackgroundAttemptGate(QUALITY_UPGRADE_RETRY_SECONDS)
    private val notifiedFailures = ConcurrentHashMap.newKeySet<String>()
    private val selectionLock = Any()
    private var playbackRendering: PlaybackRendering? = null
    private var selectionRevision = 0L
    @Volatile private var closed = false
    private val renderCacheLock = Any()
    private var renderedDocument: LyricsDocument? = null
    private var renderedDelay = Int.MIN_VALUE
    private var renderedLyrics: String? = null

    fun currentQuery(): TrackQuery? = current.get()

    /** Restores the applied identity and its cached preview without another provider request. */
    internal fun manualSelection(query: TrackQuery): ManualLyricsSelection? {
        val selection = cache.getSelection(query)?.takeUnless { it.local } ?: return null
        val candidate = selection.candidate ?: return null
        cache.getLyrics(query)?.takeIf { cached ->
            cached.candidate?.let { it.source == candidate.source && it.remoteId == candidate.remoteId } == true
        }?.let { resolver.rememberManual(ResolvedLyrics(candidate, it.document, it.selectionKey)) }
        return ManualLyricsSelection(candidate, selection.content)
    }

    fun selectionChanged() {
        if (closed) return
        synchronized(selectionLock) { tasks.cancelAll() }
        current.get()?.takeUnless(::automaticWasSuperseded)?.let { query ->
            output?.withdraw(query)
            refreshOrNotify(query)
        }
    }

    fun contentChanged() {
        if (closed) return
        current.get()?.takeUnless(::automaticWasSuperseded)?.let(::refreshOrNotify)
    }

    fun onLoad(
        query: TrackQuery,
        phase: LyricsLoadPhase,
        replacementPolicy: AutomaticReplacementPolicy,
        localTtml: (() -> LyricsDocument?)? = null,
        localEmbedded: (() -> LyricsDocument?)? = null,
    ): String? {
        val expectedRevision = synchronized(selectionLock) {
            if (closed) return null
            val previous = current.getAndSet(query)
            val externalChanged = query.isExternalPlayback && previous != query
            if (previous?.key != query.key || externalChanged) {
                selectionRevision++
                if (externalChanged) tasks.cancelAll() else tasks.cancelExcept(query.key, upgradeKey(query))
            }
            selectionRevision
        }
        val override = cache.getSelection(query)
        if (override == null && InstrumentalLyrics.isInstrumentalTitle(query.title)) return null
        return synchronized(selectionLock) {
            if (closed || !isCurrent(query) || selectionRevision != expectedRevision) return@synchronized null
            if (phase == LyricsLoadPhase.BEFORE_LOCAL) {
                val local = when {
                    override?.embedded == true -> localEmbedded?.invoke()
                    override?.candidate == null -> localTtml?.invoke()
                    else -> null
                }
                localLyrics.set(local?.let { query.key to it })
                if (local != null) {
                    selectionRevision++
                    tasks.cancel(query.key)
                    tasks.cancel(upgradeKey(query))
                    return@synchronized render(query, local)
                }
            } else if (override?.candidate == null) {
                // Reuse the local TTML document if SPW also invokes its after-missing hook.
                localLyrics.get()?.takeIf { it.first == query.key }?.let { return@synchronized render(query, it.second) }
            }
            if (override?.local == true) return@synchronized followHost(query)
            val automaticLoadAllowed = replacementPolicy.allowsAutomaticLoad(phase)
            if (override?.candidate == null && !automaticLoadAllowed) return@synchronized followHost(query)
            validatedCache(query, manual = override?.candidate != null)?.takeIf { usableCache(it, override?.candidate) }?.let { cached ->
                notifiedFailures.remove(query.key)
                if (override?.candidate == null && !tasks.contains(query.key)) {
                    startQualityUpgradeIfNeeded(query, resolvedFromCache(query, cached))
                }
                val playback = playbackLyrics(cached, override?.takeIf { it.candidate != null }?.content ?: defaultContentMode().content)
                return@synchronized render(query, playback.document, playback.encoded)
            }
            startLoad(query, override?.takeIf { it.candidate != null })
            // Delivery takes the same lock, so a fast result follows this initial handback.
            followHost(query)
        }
    }

    /** Warms disk entries and shares an unfinished speculative search with later playback. */
    fun precache(query: TrackQuery, hasLocalLyrics: Boolean = false, reference: LyricsDocument? = null): Future<*>? {
        if (closed) return null
        val override = cache.getSelection(query)
        if (override?.local == true) return null
        if (override?.candidate == null && hasLocalLyrics) return null
        if (override == null && InstrumentalLyrics.isInstrumentalTitle(query.title)) return null
        val manual = override?.takeIf { it.candidate != null }
        val baseline = if (manual == null) reference ?: referenceFor(query) else null
        if (validatedCache(query, manual = manual != null, reference = baseline)
            ?.let { usableCache(it, manual?.candidate) } == true) return null
        return startLoad(query, manual, background = true, reference = baseline)
    }

    fun searchManual(query: TrackQuery, keywords: String, source: io.github.solitaire.spwlyrics.domain.LyricsSource?,
        onStatus: (io.github.solitaire.spwlyrics.domain.ProviderSearchStatus) -> Unit = {}) =
        resolver.searchManual(query, keywords, source, onStatus)

    fun preview(candidate: LyricsCandidate): ResolvedLyrics? = resolver.fetchManual(candidate)

    /** Resolves the automatic choice without applying it or replacing a manual selection. */
    fun previewAutomatic(query: TrackQuery): ResolvedLyrics? {
        val reference = referenceFor(query)
        val level = similarityLevel()
        val cached = validatedCache(query, reference = reference)
        val resolved = cached?.candidate?.let { ResolvedLyrics(it, cached.document, cached.selectionKey) }
            ?: resolver.resolveAutomaticFully(prepareQuery(query), reference = reference, similarity = level)
        return resolved?.takeIf { it.selectionKey == resolver.selectionKey() }?.also(resolver::rememberManual)
    }

    internal fun applyManual(query: TrackQuery, candidate: LyricsCandidate, content: LyricsPlaybackContent): Boolean {
        val expectedRevision = synchronized(selectionLock) {
            if (closed || !isCurrent(query)) return false
            ++selectionRevision
        }
        tasks.cancel(upgradeKey(query))
        val resolved = resolver.fetchManual(candidate) ?: return false
        val available = resolved.document.availableParts()
        require(content.parts.any { it in available }) { "所选内容在这份歌词中不可用。" }
        val cached = resolver.toCache(resolved)
        val rendering = preparePlaybackRendering(cached, content)
        synchronized(selectionLock) {
            if (closed || !isCurrent(query) || selectionRevision != expectedRevision) return false
            tasks.cancel(query.key)
            tasks.cancel(upgradeKey(query))
            cache.putOverride(query, ManualOverride(local = false, source = candidate.source, candidate = candidate,
                parts = content.parts, romanizationFirst = content.romanizationFirst))
            cache.clearSavedLyrics(query)
            cache.putLyrics(query, cached)
            playbackRendering = rendering
            offer(query, rendering.playback.document)
            notifiedFailures.remove(query.key)
            refreshOrNotify(query)
        }
        return true
    }

    fun useLocal(query: TrackQuery): Boolean {
        if (!isCurrent(query)) return false
        synchronized(selectionLock) {
            if (!isCurrent(query)) return false
            selectionRevision++
            tasks.cancel(query.key)
            tasks.cancel(upgradeKey(query))
            cache.putOverride(query, ManualOverride(local = true))
            cache.clearSavedLyrics(query)
            notifiedFailures.remove(query.key)
            output?.followHost(query)
            refreshOrNotify(query)
        }
        return true
    }

    /** True when the current track is showing an automatically fetched karaoke document. */
    fun canDisableCurrentLyrics(query: TrackQuery): Boolean {
        if (current.get()?.key != query.key) return false
        val override = cache.getSelection(query)
        if (override?.local == true || override?.candidate != null) return false
        val cached = cache.getLyrics(query) ?: return false
        return cached.document.lines.any { it.words.isNotEmpty() }
    }

    /** Blocks automatic lyrics for this track and falls back to its local lyrics. */
    fun disableCurrentLyrics(query: TrackQuery): Boolean = useLocal(query)

    fun useAutomatic(query: TrackQuery): Boolean {
        if (!isCurrent(query)) return false
        synchronized(selectionLock) {
            if (!isCurrent(query)) return false
            selectionRevision++
            tasks.cancel(query.key)
            tasks.cancel(upgradeKey(query))
            qualityUpgradeAttempts.clear(query.key)
            cache.removeOverride(query)
            cache.clearSavedLyrics(query)
            cache.removeLyrics(query)
            output?.withdraw(query)
            notifiedFailures.remove(query.key)
            startLoad(query, null)
        }
        return true
    }

    fun setDelay(query: TrackQuery, delayMs: Int): Boolean = synchronized(selectionLock) {
        if (closed || !isCurrent(query)) return false
        val settings = delays ?: return false
        settings.set(query, delayMs)
        output?.setDelay(query, delayMs)
        refreshOrNotify(query)
        return true
    }

    /** Explicit lyric writes select the saved embedded text, including LRC and an empty lyric. */
    fun savedLyrics(query: TrackQuery) {
        synchronized(selectionLock) {
            if (closed) return
            // A path-only record survives a later library rescan that changes title/artist tags.
            cache.selectSavedLyrics(query)
            tasks.cancel(query.key)
            tasks.cancel(upgradeKey(query))
            current.get()?.takeIf { it.path == query.path }?.let { active ->
                selectionRevision++
                tasks.cancel(active.key)
                tasks.cancel(upgradeKey(active))
                localLyrics.set(null)
                output?.withdraw(active)
                refreshOrNotify(active)
            }
        }
    }

    private fun followHost(query: TrackQuery): String? {
        if (isCurrent(query)) output?.followHost(query)
        return null
    }

    private fun startLoad(query: TrackQuery, manual: ManualOverride?, background: Boolean = false,
                          reference: LyricsDocument? = if (manual == null) referenceFor(query) else null): Future<*> {
        val level = similarityLevel()
        val context = io.github.solitaire.spwlyrics.storage.LyricsCacheValidation.current(reference, level)
        return tasks.start(query.key, background, context = context) { isActive ->
            try {
                if (manual == null) {
                    val prepared = prepareQuery(query)
                    if (!isActive()) return@start
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(INITIAL_RESOLUTION_SECONDS)
                    val final = resolver.resolveAutomaticProgressively(
                        query = prepared,
                        snapshotDeadlineNanos = deadline,
                        reference = reference,
                        similarity = level,
                        background = background,
                    ) { interim ->
                        applyAutomaticResult(query, interim, isActive)
                    }
                    if (isActive()) {
                        if (final != null) applyAutomaticResult(query, final, isActive)
                        else recordAutomaticFailure(query)
                    }
                } else {
                    val fetched = resolver.fetchManual(checkNotNull(manual.candidate)) ?: return@start
                    val available = fetched.document.availableParts()
                    if (manual.parts.none { it in available }) return@start
                    val cached = resolver.toCache(fetched)
                    val rendering = preparePlaybackRendering(cached, manual.content)
                    synchronized(selectionLock) {
                        if (!isActive() || cache.getSelection(query) != manual) return@start
                        if (query.isExternalPlayback && !isCurrent(query)) return@start
                        cache.putLyrics(query, cached)
                        notifiedFailures.remove(query.key)
                        if (current.get()?.key == query.key) {
                            playbackRendering = rendering
                            offer(query, rendering.playback.document)
                            refreshOrNotify(query)
                        }
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
                if (isActive() && manual == null) recordAutomaticFailure(query)
            }
        }
    }

    private fun CachedLyrics.matches(candidate: LyricsCandidate): Boolean =
        this.candidate?.let { it.source == candidate.source && it.remoteId == candidate.remoteId } == true

    private fun usableCache(cached: CachedLyrics, manual: LyricsCandidate?): Boolean =
        // Older manual cache records lacked a candidate. Never substitute a known different song.
        manual == null || cached.candidate == null || cached.matches(manual)

    private data class PlaybackRendering(val original: CachedLyrics, val content: LyricsPlaybackContent, val playback: CachedLyrics)

    private fun preparePlaybackRendering(cached: CachedLyrics, content: LyricsPlaybackContent): PlaybackRendering {
        val selected = cached.document.selectParts(content.parts, content.romanizationFirst)
        val playback = if (selected === cached.document) cached
            else cached.copy(document = selected, encoded = SpwLyricsEncoder.encode(selected))
        return PlaybackRendering(cached, content, playback)
    }

    // Disk and the inspector keep the complete candidate so a partial application can be edited later.
    private fun playbackLyrics(cached: CachedLyrics, content: LyricsPlaybackContent): CachedLyrics =
        (playbackRendering?.takeIf { it.original === cached && it.content == content }
            ?: preparePlaybackRendering(cached, content).also { playbackRendering = it }).playback

    private fun applyAutomaticResult(query: TrackQuery, result: ResolvedLyrics, isActive: () -> Boolean) = synchronized(selectionLock) {
        if (closed || !isActive()) return@synchronized
        if (query.isExternalPlayback && !isCurrent(query)) return@synchronized
        if (automaticWasSuperseded(query)) return@synchronized
        if (result.selectionKey != resolver.selectionKey()) return@synchronized
        val reference = referenceFor(query)
        if (result.validation != io.github.solitaire.spwlyrics.storage.LyricsCacheValidation.current(reference, similarityLevel())) return@synchronized
        val cached = validatedCache(query, reference = reference)
        if (cached != null && !resolver.canReplace(cached.document, result.document)) return@synchronized
        if (cached?.document == result.document) return@synchronized
        val resolved = resolver.toCache(result)
        cache.putLyrics(query, resolved)
        notifiedFailures.remove(query.key)
        if (current.get()?.key == query.key) {
            offer(query, playbackLyrics(resolved, defaultContentMode().content).document)
            refreshOrNotify(query)
        }
    }

    private fun startQualityUpgradeIfNeeded(query: TrackQuery, resolved: ResolvedLyrics) {
        if (!resolver.shouldUpgrade(resolved.document)) return
        if (tasks.contains(upgradeKey(query)) || !qualityUpgradeAttempts.allow(query.key, force = false)) return
        tasks.start(upgradeKey(query)) { isActive ->
            if (automaticWasSuperseded(query)) return@start
            val upgraded = resolver.resolveAutomaticFully(
                prepareQuery(query),
                reference = referenceFor(query),
                similarity = similarityLevel(),
            )
            if (!isActive() || automaticWasSuperseded(query)) return@start
            val cached = validatedCache(query) ?: return@start
            if (cached.document != resolved.document) return@start
            if (upgraded != null && resolver.canReplace(cached.document, upgraded.document)) {
                applyAutomaticResult(query, upgraded, isActive)
            }
        }
    }

    private fun upgradeKey(query: TrackQuery): String = "${query.key}/upgrade"

    private fun referenceFor(query: TrackQuery): LyricsDocument? =
        if (referenceLyrics != null) referenceLyrics.invoke(query) else localReference(query)

    private fun validatedCache(query: TrackQuery, manual: Boolean = false,
                               reference: LyricsDocument? = null): CachedLyrics? {
        val cached = cache.getLyrics(query) ?: return null
        if (manual) return cached
        val validated = resolver.revalidateCached(cached, reference ?: referenceFor(query), similarityLevel()) ?: return null
        if (validated !== cached && !cache.updateValidation(query, cached, checkNotNull(validated.validation))) return null
        return validated
    }

    private fun localReference(query: TrackQuery): LyricsDocument? =
        localLyrics.get()?.takeIf { it.first == query.key }?.second

    private fun resolvedFromCache(query: TrackQuery, cached: CachedLyrics): ResolvedLyrics = ResolvedLyrics(
        candidate = cached.candidate ?: LyricsCandidate(
            source = cached.document.source,
            remoteId = "",
            title = query.title,
            artists = query.artists,
            album = query.album,
            durationMs = query.durationMs,
            externalIds = query.externalIds,
        ),
        document = cached.document,
        selectionKey = cached.selectionKey,
    )

    private fun recordAutomaticFailure(query: TrackQuery) {
        if (automaticWasSuperseded(query)) return
        notifyAutomaticFailure(query)
    }

    private fun automaticWasSuperseded(query: TrackQuery): Boolean =
        cache.getSelection(query)?.let { it.local || it.candidate != null } == true

    private fun notifyAutomaticFailure(query: TrackQuery) {
        if (isCurrent(query) && notifiedFailures.add(query.key)) {
            notify("自动加载歌词失败；可从播放器“更多 → 手动搜索歌词”重新搜索。")
        }
    }

    private fun refreshOrNotify(query: TrackQuery) {
        refreshRetrier.refresh { !closed && isCurrent(query) }
    }

    private fun render(query: TrackQuery, document: LyricsDocument, encoded: String? = null): String? {
        if (!isCurrent(query)) return null
        val delay = delays?.get(query) ?: 0
        if (output != null) return output.render(query, document, delay, encoded)
        if (document.isInstrumental) return ""
        if (delay == 0 && encoded != null) return encoded
        synchronized(renderCacheLock) {
            if (document === renderedDocument && delay == renderedDelay) renderedLyrics?.let { return it }
        }
        val result = SpwLyricsEncoder.encode(document, delay)
        synchronized(renderCacheLock) {
            renderedDocument = document
            renderedDelay = delay
            renderedLyrics = result
        }
        return result
    }

    private fun offer(query: TrackQuery, document: LyricsDocument) {
        if (isCurrent(query)) output?.offer(query, document, delays?.get(query) ?: 0)
    }

    private fun isCurrent(query: TrackQuery): Boolean = current.get()?.let {
        it.key == query.key && it.playbackSessionId == query.playbackSessionId &&
            it.playbackTrackRevision == query.playbackTrackRevision && it.playbackObjectName == query.playbackObjectName &&
            (!query.isExternalPlayback || it == query)
    } == true

    override fun close() {
        synchronized(selectionLock) {
            closed = true
            current.set(null)
            playbackRendering = null
        }
        localLyrics.set(null)
        synchronized(renderCacheLock) {
            renderedDocument = null
            renderedLyrics = null
        }
        output?.close()
        tasks.close()
        resolver.close()
    }

    private companion object {
        const val INITIAL_RESOLUTION_SECONDS = 10L
        const val QUALITY_UPGRADE_RETRY_SECONDS = 60L
    }
}
