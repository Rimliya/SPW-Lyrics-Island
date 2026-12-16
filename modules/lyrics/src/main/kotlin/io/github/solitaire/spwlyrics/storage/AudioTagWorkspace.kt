package io.github.solitaire.spwlyrics.storage

import java.nio.file.Files
import java.nio.file.Path

/** Both moves must remain on the same filesystem as the song. */
internal class AudioTagWorkspace(target: Path) {
    private val directory = Files.createTempDirectory(target.parent, ".spw-write-")
    private val extension = target.fileName.toString().substringAfterLast('.')
    val stage: Path = directory.resolve(".spw-write-edited.$extension")
    val recovery: Path = directory.resolve(".spw-write-original.$extension")

    fun recycle(): String {
        listOf(stage, recovery, directory).forEach { runCatching { Files.deleteIfExists(it) } }
        return if (Files.exists(directory)) "临时文件未能清理：$directory。" else ""
    }
}
