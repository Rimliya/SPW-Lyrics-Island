package io.github.solitaire.spwlyricsisland.audio

import org.jaudiotagger.audio.generic.GenericTag
import org.jaudiotagger.audio.wav.chunk.WavInfoIdentifier
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.aiff.AiffTag
import org.jaudiotagger.tag.wav.WavTag
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Synchronize the legacy text fields of the staged copy without touching global tag library options. */
internal object ContainerTextTags {
    fun writable(container: Tag): Tag {
        if (container !is WavTag) return container
        if (container.getID3Tag() == null) container.setID3Tag(WavTag.createDefaultID3Tag())
        if (container.isExistingInfoTag && !container.isExistingId3Tag) container.syncToId3FromInfoIfEmpty()
        return container.getID3Tag()
    }

    /** Lyrics, artwork and other ID3-only fields must never be sent through GenericTag. */
    fun syncInfo(container: Tag, edits: Map<FieldKey, String>) {
        if (container !is WavTag || !container.isExistingInfoTag) return
        for ((key, value) in edits) {
            if (key !in GenericTag.getSupportedKeys() || WavInfoIdentifier.getByFieldKey(key) == null) continue
            if (value.isEmpty()) container.infoTag.deleteField(key) else container.infoTag.setField(key, value)
        }
    }

    private val legacy = mapOf(
        "NAME" to FieldKey.TITLE, "AUTH" to FieldKey.ARTIST, "(c) " to FieldKey.COPYRIGHT, "ANNO" to FieldKey.COMMENT,
    )

    /** jaudiotagger writes ID3 but leaves previous AIFF text chunks intact. Rewrite only edited chunks. */
    fun syncAiff(file: File, container: Tag, edits: Map<FieldKey, String>) {
        if (container !is AiffTag || edits.keys.none { it in legacy.values }) return
        val changes = mutableListOf<Change>()
        RandomAccessFile(file, "r").use { input ->
            check(input.readInt() == 0x464f524d) { "AIFF FORM 头无效。" }
            val end = 8L + input.readUnsignedSize()
            check(end in 12..input.length()) { "AIFF FORM 长度无效。" }
            var offset = 12L
            while (offset + 8 <= end) {
                input.seek(offset)
                val id = ByteArray(4).also(input::readFully)
                val length = input.readUnsignedSize()
                val next = offset + 8 + length
                check(next <= end) { "AIFF 块长度无效。" }
                val key = legacy[id.toString(Charsets.US_ASCII)]
                val text = edits[key]
                val paddedEnd = minOf(end, next + (length and 1L))
                if (text != null) changes += Change(offset, paddedEnd, id, text.toByteArray(Charsets.UTF_8))
                offset = paddedEnd
            }
        }
        if (changes.isEmpty()) return
        val temp = Files.createTempFile(file.toPath().parent, ".spw-write-aiff-", ".tmp")
        try {
            RandomAccessFile(file, "r").use { input ->
                RandomAccessFile(temp.toFile(), "rw").use { output ->
                    input.seek(4)
                    val oldSize = input.readUnsignedSize()
                    input.seek(0)
                    val buffer = ByteArray(128 * 1024)
                    fun copyUntil(stop: Long) {
                        while (input.filePointer < stop) {
                            val n = minOf(buffer.size.toLong(), stop - input.filePointer).toInt()
                            input.readFully(buffer, 0, n)
                            output.write(buffer, 0, n)
                        }
                    }
                    for (change in changes) {
                        copyUntil(change.start)
                        if (change.bytes.isNotEmpty()) {
                            output.write(change.id)
                            output.writeInt(change.bytes.size)
                            output.write(change.bytes)
                            if (change.bytes.size % 2 != 0) output.write(0)
                        }
                        input.seek(change.end)
                    }
                    copyUntil(input.length())
                    val size = oldSize + output.length() - input.length()
                    check(size in 4..0xffff_ffffL) { "AIFF 文件过大。" }
                    output.seek(4)
                    output.writeInt(size.toInt())
                }
            }
            Files.move(temp, file.toPath(), REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private data class Change(val start: Long, val end: Long, val id: ByteArray, val bytes: ByteArray)
    private fun RandomAccessFile.readUnsignedSize() = readInt().toLong() and 0xffff_ffffL
}
