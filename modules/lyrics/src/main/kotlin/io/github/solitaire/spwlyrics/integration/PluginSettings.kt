package io.github.solitaire.spwlyrics.integration

import io.github.solitaire.spwlyrics.diagnostics.LogLevel
import com.xuncorp.spw.workshop.api.UnstableSpwWorkshopApi
import com.xuncorp.spw.workshop.api.config.ConfigHelper
import com.xuncorp.spw.workshop.api.config.ConfigManager
import io.github.solitaire.spwlyrics.application.AutomaticReplacementPolicy
import io.github.solitaire.spwlyrics.domain.*
import io.github.solitaire.spwlyrics.domain.LyricsSimilarity
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer

@OptIn(UnstableSpwWorkshopApi::class)
class PluginSettings(
    private val manager: ConfigManager,
    private val onSelectionChanged: () -> Unit = {},
    private val notify: (String) -> Unit = {},
    private val onLogLevel: (LogLevel) -> Unit = {},
    private val onContentChanged: (selectionChanged: Boolean) -> Unit = {},
) : AutoCloseable {
    private val initialConfig = manager.getConfig(CONFIG_FILE)
    private val replacementPolicy = AtomicReference(readPolicy(initialConfig))
    private val similarityLevel = AtomicReference(readSimilarity(initialConfig))
    private val prefetchNext = AtomicReference(readPrefetch(initialConfig))
    private val contentMode = AtomicReference(readContentMode(initialConfig))
    private val selection = AtomicReference(readSelection(initialConfig).getOrDefault(LyricsPreferences()))
    private val shareKey = AtomicReference(initialConfig.get("lrcshare_api_key", "").trim())
    private var invalidInput: String? = null
    private val listener = Consumer<ConfigHelper> {
        // SPW saves settings through a separate helper; the callback can still hold cached values.
        if (!it.reload()) return@Consumer
        onLogLevel(readLevel(it))
        val nextContent = readContentMode(it)
        val contentChanged = contentMode.getAndSet(nextContent) != nextContent
        val nextPolicy = readPolicy(it)
        val policyChanged = replacementPolicy.getAndSet(nextPolicy) != nextPolicy
        val nextSimilarity = readSimilarity(it)
        val similarityChanged = similarityLevel.getAndSet(nextSimilarity) != nextSimilarity
        prefetchNext.set(readPrefetch(it))
        val next = readSelection(it)
        val changed = next.getOrNull()?.let { value -> selection.getAndSet(value) != value } ?: false
        val invalid = next.exceptionOrNull()?.message
        if (invalid != null && invalid != invalidInput) notify("排序未生效，已保留上一次有效设置。$invalid")
        invalidInput = invalid
        val key = it.get("lrcshare_api_key", "").trim()
        val selectionChanged = shareKey.getAndSet(key) != key || changed || policyChanged || similarityChanged
        if (selectionChanged) onSelectionChanged()
        if (contentChanged) onContentChanged(selectionChanged)
    }

    init {
        onLogLevel(readLevel(initialConfig))
        manager.addConfigChangeListener(CONFIG_FILE, listener)
        readSelection(initialConfig).exceptionOrNull()?.message?.let { notify("排序配置无效，暂用默认顺序。$it") }
    }

    private fun readLevel(config: ConfigHelper) = LogLevel.parse(config.get("log_level", LogLevel.NORMAL.configValue))

    fun automaticReplacementPolicy(): AutomaticReplacementPolicy = replacementPolicy.get()
    fun lyricsPreferences(): LyricsPreferences = selection.get()
    fun lrcShareApiKey(): String = shareKey.get()
    fun defaultLyricsContent(): LyricsContentMode = contentMode.get()
    private fun readContentMode(config: ConfigHelper): LyricsContentMode =
        LyricsContentMode.fromConfigValue(config.get("default_lyrics_content", LyricsContentMode.DEFAULT.configValue))

    fun similarityLevel(): LyricsSimilarity.Level = similarityLevel.get()
    fun prefetchNextTrack(): Boolean = prefetchNext.get()

    private fun readSelection(config: ConfigHelper): Result<LyricsPreferences> = runCatching {
        LyricsPreferenceInput.parse(config.get("lyrics_priority_mode", "type_first"),
            config.get("lyrics_quality_order", LyricsPreferenceInput.DEFAULT_QUALITIES),
            config.get("lyrics_source_order", LyricsPreferenceInput.DEFAULT_SOURCES))
    }

    fun resetSelection(): Boolean {
        val config = manager.getConfig(CONFIG_FILE)
        if (!config.reload()) return false
        config.set("lyrics_priority_mode", "type_first")
        config.set("lyrics_quality_order", LyricsPreferenceInput.DEFAULT_QUALITIES)
        config.set("lyrics_source_order", LyricsPreferenceInput.DEFAULT_SOURCES)
        if (!config.save()) return false
        invalidInput = null
        if (selection.getAndSet(LyricsPreferences()) != LyricsPreferences()) onSelectionChanged()
        return true
    }

    override fun close() {
        manager.removeConfigChangeListener(listener)
    }

    private fun readSimilarity(config: ConfigHelper): LyricsSimilarity.Level =
        LyricsSimilarity.Level.fromConfigValue(config.get(SIMILARITY_LEVEL_KEY, LyricsSimilarity.Level.STANDARD.configValue))

    private fun readPrefetch(config: ConfigHelper): Boolean = config.get(PREFETCH_NEXT_KEY, true)

    private fun readPolicy(config: ConfigHelper): AutomaticReplacementPolicy =
        AutomaticReplacementPolicy.fromConfigValue(
            config.get(REPLACEMENT_POLICY_KEY, AutomaticReplacementPolicy.ALWAYS.configValue),
        )

    companion object {
        const val CONFIG_FILE = "spw-lyrics.json"
        const val REPLACEMENT_POLICY_KEY = "automatic_replacement_policy"
        const val SIMILARITY_LEVEL_KEY = "similarity_level"
        const val PREFETCH_NEXT_KEY = "prefetch_next_track"
    }
}
