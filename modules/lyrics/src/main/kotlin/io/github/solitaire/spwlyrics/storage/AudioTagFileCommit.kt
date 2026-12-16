package io.github.solitaire.spwlyrics.storage

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes

internal class AudioTagRollbackFailure(recovery: Path, cause: Exception) :
    IllegalStateException("无法安全回退，请停止播放并核对当前文件。原件副本保留在 $recovery", cause)

/** An open file must never cause a downgrade to an in-place write. */
internal object AudioTagFileCommit {
    fun openForWrite(target: Path): FileChannel = try {
        // Open the existing file without creating or truncating it.
        FileChannel.open(target, WRITE)
    } catch (error: IOException) {
        val reason = when (error) {
            is AccessDeniedException -> error.reason ?: "访问被拒绝"
            else -> error.message ?: error.javaClass.simpleName
        }
        throw IllegalStateException(
            "无法以写入方式打开歌曲（$reason），原文件未修改。请检查文件权限，或停止播放和同步后重试。",
            error,
        )
    }

    fun <T> commit(stage: Path, target: Path, recovery: Path, ensureUnchanged: () -> Unit, verify: () -> T): T {
        for (file in listOf(stage, recovery)) FileChannel.open(file, WRITE).use { it.force(true) }
        val staged = Files.readAttributes(stage, BasicFileAttributes::class.java)
        ensureUnchanged()
        try {
            Files.move(stage, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (error: FileSystemException) {
            throw IllegalStateException("无法原子替换歌曲，原文件未修改。请停止播放、关闭占用程序并确认磁盘支持原子替换后重试。", error)
        }
        try {
            return verify()
        } catch (error: Exception) {
            try {
                val current = Files.readAttributes(target, BasicFileAttributes::class.java)
                check(current.fileKey() == staged.fileKey() && current.size() == staged.size() &&
                    current.lastModifiedTime() == staged.lastModifiedTime()) { "校验时歌曲文件已被替换。" }
                Files.move(recovery, target, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (restore: Exception) {
                error.addSuppressed(restore)
                throw AudioTagRollbackFailure(recovery, error)
            }
            throw IllegalStateException("写入校验失败，已回退原文件，草稿保留，可重试。", error)
        }
    }
}
