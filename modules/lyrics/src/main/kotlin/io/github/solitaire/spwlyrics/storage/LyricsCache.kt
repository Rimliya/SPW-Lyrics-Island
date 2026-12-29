package io.github.solitaire.spwlyrics.storage

import io.github.solitaire.spwlyrics.codec.SpwLyricsEncoder
import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.domain.LyricsFormat
import io.github.solitaire.spwlyrics.domain.LyricsPart
import io.github.solitaire.spwlyrics.domain.LyricsPlaybackContent
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.TrackQuery
import java.nio.charset.StandardCharsets
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.FileTime
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.LinkedHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CachedLyrics(
    val document: LyricsDocument,
    val encoded: String? = null,
    val savedAtEpochMs: Long,
    val modelVersion: Int = LYRICS_CACHE_MODEL_VERSION,
    val encoderVersion: Int = SpwLyricsEncoder.VERSION,
    val recordingIds: Map<String, String> = emptyMap(),
    val selectionKey: String = "",
    val candidate: LyricsCandidate? = null,
    val validation: LyricsCacheValidation? = null,
)

@Serializable
data class ManualOverride(
    val local: Boolean,
    val source: LyricsSource? = null,
    val candidate: LyricsCandidate? = null,
    val modelVersion: Int = MANUAL_OVERRIDE_MODEL_VERSION,
    val embedded: Boolean = false,
    val parts: Set<LyricsPart> = LyricsPart.ALL,
    val romanizationFirst: Boolean = false,
) {
    internal val content get() = LyricsPlaybackContent(parts, romanizationFirst)
}

const val LYRICS_CACHE_MODEL_VERSION = 6
const val MANUAL_OVERRIDE_MODEL_VERSION = 2
const val DEFAULT_LYRICS_CACHE_BYTES = 128L * 1024 * 1024

data class CacheMaintenanceResult(
    val beforeBytes: Long,
    val afterBytes: Long,
    val deletedFiles: Int,
) {
    val removedBytes: Long get() = (beforeBytes - afterBytes).coerceAtLeast(0)
}

interface LyricsCache {
    fun getLyrics(query: TrackQuery): CachedLyrics?
    /**
     * Fast presence check for batch listings. Implementations may skip decoding cached JSON and
     * therefore only report a likely hit; normal playback still validates the entry before use.
     */
    fun hasLyrics(query: TrackQuery): Boolean = getLyrics(query) != null
    fun putLyrics(query: TrackQuery, lyrics: CachedLyrics)
    fun removeLyrics(query: TrackQuery)
    /** Implementations may persist a successful recheck only if the original entry is still current. */
    fun updateValidation(query: TrackQuery, expected: CachedLyrics, validation: LyricsCacheValidation): Boolean = false
    fun getOverride(query: TrackQuery): ManualOverride?
    fun putOverride(query: TrackQuery, override: ManualOverride)
    fun removeOverride(query: TrackQuery)

    /** Publish the selection only after its dependent files have been stored. */
    fun replaceSelection(query: TrackQuery, choice: ManualOverride?, lyrics: CachedLyrics? = null) {
        if (choice == null) removeOverride(query) else putOverride(query, choice)
        clearSavedLyrics(query)
        if (lyrics != null) putLyrics(query, lyrics) else if (choice == null) removeLyrics(query)
    }

    fun getSelection(query: TrackQuery): ManualOverride? =
        getOverride(savedLyricsQuery(query))?.takeIf { it.local && it.embedded } ?: getOverride(query)

    fun selectSavedLyrics(query: TrackQuery) = putOverride(savedLyricsQuery(query), ManualOverride(local = true, embedded = true))

    fun clearSavedLyrics(query: TrackQuery) {
        val saved = savedLyricsQuery(query)
        if (getOverride(saved)?.embedded == true) putOverride(saved, ManualOverride(local = false))
    }
}

/** File selection survives rescans that change the library's title and artist metadata. */
private fun savedLyricsQuery(query: TrackQuery) = if (query.isExternalPlayback) query
    else TrackQuery("", emptyList(), "", path = query.path)

class FileLyricsCache(
    private val root: Path,
    private val clock: Clock = Clock.systemUTC(),
    private val successTtl: Duration = Duration.ofDays(30),
) : LyricsCache {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val layout = ReadableCacheLayout(root)
    private val memory = object : LinkedHashMap<String, CachedLyrics>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedLyrics>?): Boolean = size > 64
    }
    private val overrides = object : LinkedHashMap<OverrideKey, ManualOverride?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<OverrideKey, ManualOverride?>?): Boolean =
            size > 64
    }
    private val trackLocks = Array(32) { Any() }
    private val maintenanceLock = Any()

    init {
        Files.createDirectories(root)
    }

    override fun getLyrics(query: TrackQuery): CachedLyrics? {
        val key = query.key
        synchronized(memory) { memory[key]?.takeIf(::validLyrics)?.let { return it } }
        return synchronized(trackLock(key)) {
            synchronized(memory) { memory[key]?.takeIf(::validLyrics)?.let { return it } }
            val stored = read(layout.lyrics(query))?.let { runCatching { json.decodeFromString<CachedLyrics>(it) }.getOrNull() }
                // The v11 document is still usable offline. Rebuild only its playback encoding.
                ?.let { if (it.encoderVersion == 11) it.copy(encoderVersion = SpwLyricsEncoder.VERSION, encoded = null) else it }
                ?.takeIf(::validLyrics)
                ?.let { if (it.encoded == null) it.copy(encoded = SpwLyricsEncoder.encode(it.document)) else it }
            stored?.let { synchronized(memory) { memory[key] = it } }
            stored
        }
    }

    override fun hasLyrics(query: TrackQuery): Boolean {
        synchronized(memory) { memory[query.key]?.takeIf(::validLyrics)?.let { return true } }
        val modified = runCatching { Files.getLastModifiedTime(layout.lyrics(query)).toMillis() }.getOrNull()
            ?: return false
        return !expired(modified, successTtl)
    }

    override fun putLyrics(query: TrackQuery, lyrics: CachedLyrics) {
        val key = query.key
        synchronized(trackLock(key)) {
            write(layout.lyrics(query), json.encodeToString(lyrics))
            synchronized(memory) { memory[key] = lyrics }
        }
    }

    override fun removeLyrics(query: TrackQuery) {
        val key = query.key
        synchronized(trackLock(key)) {
            val path = layout.lyrics(query)
            if (Files.isDirectory(path, NOFOLLOW_LINKS)) throw IOException("歌词缓存路径已被文件夹占用。")
            Files.deleteIfExists(path)
            synchronized(memory) { memory.remove(key) }
        }
    }

    override fun updateValidation(query: TrackQuery, expected: CachedLyrics, validation: LyricsCacheValidation): Boolean =
        synchronized(trackLock(query.key)) {
            val current = getLyrics(query) ?: return@synchronized false
            if (current != expected || getSelection(query)?.let { it.local || it.candidate != null } == true)
                return@synchronized false
            val updated = current.copy(validation = validation)
            synchronized(memory) { memory[query.key] = updated }
            // A read-only cache can still serve a verified entry for this session.
            try { write(layout.lyrics(query), json.encodeToString(updated)) } catch (_: IOException) { }
            true
        }

    // Serialize path-only records and track selections together. Never acquire a track lock inside
    // an override read: validation already holds the track lock and can inspect a different path key.
    override fun getSelection(query: TrackQuery): ManualOverride? =
        synchronized(overrides) { super.getSelection(query) }

    override fun getOverride(query: TrackQuery): ManualOverride? = synchronized(overrides) {
        val path = layout.override(query)
        val key = OverrideKey(query.key, stamp(path))
        if (overrides.containsKey(key)) return@synchronized overrides[key]
        val stored = read(path)?.let(::decodeOverride)
        overrides[key] = stored
        stored
    }

    private fun decodeOverride(text: String): ManualOverride? =
        runCatching { json.decodeFromString<ManualOverride>(text) }.getOrNull()
            ?.takeIf { it.modelVersion == MANUAL_OVERRIDE_MODEL_VERSION }

    private data class Record(val path: Path, val text: String?, val choice: ManualOverride?)

    /** Fail before writing if an existing manual choice cannot be understood or safely replaced. */
    private fun existing(query: TrackQuery): Record {
        val path = layout.override(query)
        if (Files.notExists(path, NOFOLLOW_LINKS)) return Record(path, null, null)
        val text = if (Files.isRegularFile(path, NOFOLLOW_LINKS)) read(path) else null
        val choice = text?.let(::decodeOverride)
            ?: throw IOException("无法读取手动匹配记录，已保留原文件。请检查文件内容和版本。")
        return Record(path, text, choice)
    }

    private fun store(path: Path, text: String?) {
        if (text == null) Files.deleteIfExists(path) else write(path, text)
    }

    override fun putOverride(query: TrackQuery, override: ManualOverride) =
        changeSelection(query, override, clearSaved = false)

    override fun removeOverride(query: TrackQuery) = changeSelection(query, null, clearSaved = false)

    override fun replaceSelection(query: TrackQuery, choice: ManualOverride?, lyrics: CachedLyrics?) =
        changeSelection(query, choice, clearSaved = true, lyrics)

    private fun changeSelection(query: TrackQuery, choice: ManualOverride?, clearSaved: Boolean,
                                lyrics: CachedLyrics? = null) {
        val key = query.key
        synchronized(trackLock(key)) {
            synchronized(overrides) {
                val primary = existing(query)
                val savedQuery = savedLyricsQuery(query)
                val saved = if (clearSaved && key != savedQuery.key)
                    existing(savedQuery).takeIf { it.choice?.embedded == true } else null
                val updates = buildList {
                    add(primary to choice?.let { json.encodeToString(it) })
                    if (saved != null) add(saved to json.encodeToString(ManualOverride(local = false)))
                }.filter { (record, next) -> record.text != next }
                var completed = 0
                try {
                    for ((record, next) in updates) {
                        store(record.path, next)
                        completed++
                    }
                    when {
                        lyrics != null -> putLyrics(query, lyrics)
                        clearSaved && choice == null -> removeLyrics(query)
                        else -> synchronized(memory) { memory.remove(key) }
                    }
                } catch (failure: Exception) {
                    // Roll back only our own writes, never overwrite an intervening external edit.
                    for ((record, next) in updates.take(completed).asReversed()) {
                        try {
                            val unchanged = if (next == null) Files.notExists(record.path, NOFOLLOW_LINKS)
                                else read(record.path) == next
                            if (unchanged) store(record.path, record.text)
                        } catch (rollback: Exception) {
                            failure.addSuppressed(rollback)
                        }
                    }
                    throw failure
                } finally {
                    invalidateOverrides(query)
                    if (saved != null) invalidateOverrides(savedQuery)
                }
            }
        }
    }

    fun prune(maxBytes: Long = DEFAULT_LYRICS_CACHE_BYTES, protect: TrackQuery? = null): CacheMaintenanceResult =
        maintain(maxBytes, protect, clearAll = false)

    fun clearCachedLyrics(): CacheMaintenanceResult =
        maintain(0L, protect = null, clearAll = true)

    private fun maintain(maxBytes: Long, protect: TrackQuery?, clearAll: Boolean): CacheMaintenanceResult =
        synchronized(maintenanceLock) {
            val protectedPath = protect?.let { layout.lyrics(it).toAbsolutePath().normalize() }
            val files = runCatching {
                Files.list(layout.lyricsDirectory).use { paths ->
                    paths.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".json", true) }
                        .map { path ->
                            val size = runCatching { Files.size(path) }.getOrDefault(0L)
                            val modified = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrDefault(0L)
                            CacheFile(path.toAbsolutePath().normalize(), size, modified)
                        }
                        .toList()
                }
            }.getOrDefault(emptyList())
            val before = files.sumOf(CacheFile::bytes)
            var remaining = before
            val target = if (clearAll) 0L else (maxBytes * 9 / 10).coerceAtLeast(0L)
            var deleted = 0
            for (file in files.sortedBy(CacheFile::lastModified)) {
                if (!clearAll && remaining <= target) break
                if (file.path == protectedPath) continue
                if (!clearAll && Files.isRegularFile(layout.overridesDirectory.resolve(file.path.fileName))) continue
                if (runCatching { Files.deleteIfExists(file.path) }.getOrDefault(false)) {
                    remaining -= file.bytes
                    deleted++
                }
            }
            if (deleted > 0) synchronized(memory) { memory.clear() }
            CacheMaintenanceResult(before, remaining.coerceAtLeast(0), deleted)
        }

    private data class CacheFile(val path: Path, val bytes: Long, val lastModified: Long)
    private fun invalidateOverrides(query: TrackQuery) = synchronized(overrides) {
        val iterator = overrides.keys.iterator()
        while (iterator.hasNext()) if (iterator.next().query == query.key) iterator.remove()
    }

    private fun stamp(path: Path): FileStamp? = runCatching {
        Files.readAttributes(path, BasicFileAttributes::class.java)
            .takeIf { it.isRegularFile }
            ?.let { FileStamp(it.size(), it.lastModifiedTime(), it.fileKey()) }
    }.getOrNull()

    private fun trackLock(key: String): Any = trackLocks[(key.hashCode() and Int.MAX_VALUE) % trackLocks.size]

    private fun validLyrics(value: CachedLyrics): Boolean =
        value.modelVersion == LYRICS_CACHE_MODEL_VERSION && value.encoderVersion == SpwLyricsEncoder.VERSION &&
            (value.document.format != LyricsFormat.TTML || value.document.rawTtml != null) &&
            !expired(value.savedAtEpochMs, successTtl)

    private fun expired(epochMs: Long, ttl: Duration): Boolean =
        Instant.ofEpochMilli(epochMs).plus(ttl).isBefore(clock.instant())

    private fun read(path: Path): String? = if (Files.isRegularFile(path)) {
        runCatching { Files.readString(path, StandardCharsets.UTF_8) }.getOrNull()
    } else {
        null
    }

    private fun write(path: Path, content: String) {
        Files.createDirectories(path.parent)
        val temporary = Files.createTempFile(path.parent, path.fileName.toString(), ".tmp")
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8)
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private data class FileStamp(val size: Long, val modified: FileTime, val fileKey: Any?)
    private data class OverrideKey(val query: String, val stamp: FileStamp?)

}
