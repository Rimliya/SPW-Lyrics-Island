package io.github.solitaire.spwlyricsisland

import com.google.gson.JsonParser
import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint
import io.github.solitaire.spwisland.core.IslandBackgroundStyle
import io.github.solitaire.spwisland.core.IslandSettings
import io.github.solitaire.spwlyrics.integration.BassTimingAudioDecoder
import io.github.solitaire.spwlyrics.integration.workspace.LyricsWorkspacePageRegistry

/** Host-free smoke test for the combined adapter and merged resources. */
fun main() {
    val preferences = resource("/preference_config.json")
    check(preferences.contains("\"island.json\"")) { "island.json is missing from merged preferences" }
    check(preferences.contains("\"spw-lyrics.json\"")) { "spw-lyrics.json is missing from merged preferences" }
    check(preferences.contains("\"tag-workbench.json\"")) {
        "tag-workbench.json is missing from merged preferences"
    }
    val island = JsonParser.parseString(preferences).asJsonObject.getAsJsonArray("configs")
        .map { it.asJsonObject }.filter { it.get("config")?.asString == "island.json" }
        .flatMap { it.getAsJsonArray("preferences").map { row -> row.asJsonObject } }
    val queue = island.single { it.get("key")?.asString == "control_playback_queue" }
    val action = island.single { it.get("on_click")?.asString?.endsWith(".exportObsFilter") == true }
    val ref = action.get("on_click").asString
    val method = Class.forName(ref.substringBeforeLast('.'), false, ResourceAnchor::class.java.classLoader)
        .getMethod(ref.substringAfterLast('.'))
    check(java.lang.reflect.Modifier.isStatic(method.modifiers) && method.returnType == Void.TYPE)
    check(resource("/obs/SPW-Spout-Scene.lua").contains("spw_spout_scene_v1"))
    check(resource("/obs/README.md").contains("SPW-Spout-Scene.lua"))
    check(!queue.get("default_value").asBoolean && !IslandSettings().controlPlaybackQueue)
    val styles = island.single { it.get("key")?.asString == "background_style" }
    val values = styles.getAsJsonArray("entry_values").map { it.asString }
    check(values.size == styles.getAsJsonArray("entries").size())
    check(values == IslandBackgroundStyle.entries.map { it.storageName })
    check(styles.get("default_value").asString == IslandSettings().backgroundStyle.storageName)
    check(resourceBytes("/native/spw-island-engine.dll").size > 1024)
    check(ResourceAnchor::class.java.getResource("/native/spw-spectrum.exe") == null)
    check(resource("/META-INF/extensions.idx").trim() ==
        SPWLyricsIslandPlaybackExtension::class.java.name) { "Unexpected extension registration" }
    check(ResourceAnchor::class.java.getResourceAsStream("/native/windows-x64/ffmpeg.exe") == null) {
        "Media Runtime ffmpeg leaked into the BASS-only package"
    }
    check(ResourceAnchor::class.java.getResourceAsStream("/licenses/media-runtime/LICENSE") == null) {
        "Media Runtime license leaked into the BASS-only package"
    }
    checkNotNull(BassTimingAudioDecoder::class.java) { "Host-BASS timing decoder is missing" }
    checkNotNull(Class.forName("io.github.univers629.spwtagworkbench.EmbeddedWorkbenchRuntime")) {
        "Embedded Tag Workbench runtime is missing"
    }
    check(resource("/i18n/strings-zh.properties").isNotBlank()) {
        "Embedded Tag Workbench translations are missing"
    }
    check(resourceBytes("/native/win-x64/ebur128.dll").size > 1024) {
        "Embedded Tag Workbench ReplayGain native library is missing"
    }
    check(resource("/licenses/tag-workbench/THIRD_PARTY_NOTICES.md").contains("libebur128")) {
        "Embedded Tag Workbench third-party notice is missing"
    }
    check(resource("/licenses/tag-workbench/libebur128-COPYING.txt").contains("Permission is hereby granted")) {
        "Embedded Tag Workbench native license is missing"
    }
    LyricsWorkspacePageRegistry.setWorkbench(EmbeddedTagWorkbenchPage)
    try {
        check(LyricsWorkspacePageRegistry.workbench === EmbeddedTagWorkbenchPage) {
            "Combined Tag Workbench page registration failed"
        }
    } finally {
        LyricsWorkspacePageRegistry.setWorkbench(null)
    }

    TagPlaybackBridge.stop()
    val extension = SPWLyricsIslandPlaybackExtension()
    val item = PlaybackExtensionPoint.MediaItem(
        title = "Adapter check",
        artist = "SPW Lyrics Island",
        album = "Verification",
        albumArtist = "SPW Lyrics Island",
        path = "C:\\verification\\adapter-check.mp3",
    )
    extension.onBeforeLoadLyrics(item)
    extension.onAfterLoadLyrics(item)
    extension.onStateChanged(PlaybackExtensionPoint.State.Ready)
    extension.onIsPlayingChanged(true)
    extension.onPositionUpdated(1_000)
    extension.onSeekTo(1_000)
    extension.onLyricsLineUpdated(null)
    extension.onLyricsLinesUpdated(emptyList())
    extension.onLyricsLineUpdated(
        PlaybackExtensionPoint.LyricsLine(0, 1_000, emptyList(), "adapter check", null),
    )
    TagPlaybackBridge.stop()
    println("PASS: merged preferences, BASS decoder, extension registration, and playback delegates")
}

private fun resource(name: String): String =
    checkNotNull(ResourceAnchor::class.java.getResourceAsStream(name)) { "Missing resource: $name" }
        .bufferedReader()
        .use { it.readText() }
private fun resourceBytes(name: String): ByteArray =
    checkNotNull(ResourceAnchor::class.java.getResourceAsStream(name)) { "Missing resource: $name" }
        .use { it.readBytes() }
private object ResourceAnchor
