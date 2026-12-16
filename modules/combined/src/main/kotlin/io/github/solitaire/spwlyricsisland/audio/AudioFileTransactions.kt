package io.github.solitaire.spwlyricsisland.audio

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinNT
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Shared by both editors, batch jobs and picture deletion. The map monitor never covers I/O. */
internal object AudioFileTransactions {
    private class Queue {
        val lock = ReentrantLock(true)
        val pending = mutableSetOf<String>()
        var users = 0
    }

    private val queues = mutableMapOf<Path, Queue>()
    private val sequence = AtomicLong()
    val generation: Long get() = sequence.get()
    private val listeners = CopyOnWriteArrayList<WeakReference<(String) -> Unit>>()

    /** The cache owns its callback. Disposed loaders must not be retained by the shared writer. */
    fun onChange(invalidate: (String) -> Unit) {
        listeners.removeIf { it.get() == null }
        listeners += WeakReference(invalidate)
    }

    fun <T> edit(file: Path, fields: Set<String>, operation: (Path, Stamp) -> T): T {
        val path = file.toRealPath()
        val queue = synchronized(queues) {
            queues.getOrPut(path, ::Queue).also {
                val conflict = fields.intersect(it.pending)
                check(conflict.isEmpty()) { "另一次保存正在修改 ${conflict.joinToString()}，请重新读取后确认。" }
                it.pending.addAll(fields)
                it.users++
            }
        }
        try {
            return queue.lock.withLock { operation(path, stamp(path)) }
        } finally {
            synchronized(queues) {
                queue.pending.removeAll(fields)
                if (--queue.users == 0) queues.remove(path)
            }
        }
    }

    data class Stamp(val size: Long, val modified: FileTime, val key: Any?, val change: Any) {
        fun verify(path: Path) {
            check(this == stamp(path)) { "保存期间歌曲文件已改变，原件未替换。请重新读取后确认。" }
        }

        fun prepare(stage: Path) {
            if (Files.getLastModifiedTime(stage) == modified) {
                Files.setLastModifiedTime(stage, FileTime.fromMillis(maxOf(System.currentTimeMillis(), modified.toMillis() + 1)))
            }
        }
    }

    fun changed(path: Path, requested: String = path.toString()) {
        sequence.incrementAndGet()
        for (listener in listeners) {
            val invalidate = listener.get() ?: continue
            runCatching {
                invalidate(path.toString())
                if (path.toString() != requested) invalidate(requested)
            }
        }
    }

    fun stamp(path: Path): Stamp {
        val basic = Files.readAttributes(path, BasicFileAttributes::class.java)
        check(basic.isRegularFile) { "请选择本地歌曲文件。" }
        // Unlike mtime, change time advances even if another editor restores the modification time.
        val (links, change) = when {
            "unix" in path.fileSystem.supportedFileAttributeViews() ->
                Files.readAttributes(path, "unix:nlink,ctime").let { (it["nlink"] as Number).toInt() to it["ctime"] }
            path.fileSystem.separator == "\\" -> windowsInfo(path)
            else -> null to null
        }
        check(links == null || links == 1) { "此歌曲有多个硬链接，原子替换会拆散链接。请先另存为独立文件。" }
        return Stamp(basic.size(), basic.lastModifiedTime(), basic.fileKey(), change ?: digest(path))
    }

    private fun windowsInfo(path: Path): Pair<Int?, Long?> {
        val api = Kernel32.INSTANCE
        val handle = api.CreateFile(
            path.toString(), 0, WinNT.FILE_SHARE_READ or WinNT.FILE_SHARE_WRITE or WinNT.FILE_SHARE_DELETE,
            null, WinNT.OPEN_EXISTING, WinNT.FILE_ATTRIBUTE_NORMAL, null,
        )
        if (handle == WinBase.INVALID_HANDLE_VALUE) return null to null
        try {
            val info = WinBase.FILE_STANDARD_INFO()
            val basic = WinBase.FILE_BASIC_INFO()
            val links = if (api.GetFileInformationByHandleEx(handle, WinBase.FileStandardInfo, info.pointer, DWORD(info.size().toLong()))) {
                info.read()
                info.NumberOfLinks.takeIf { it > 0 }
            } else null
            val time = if (api.GetFileInformationByHandleEx(handle, WinBase.FileBasicInfo, basic.pointer, DWORD(basic.size().toLong()))) {
                basic.read()
                basic.ChangeTime.value.takeIf { it != 0L }
            } else null
            return links to time
        } finally {
            api.CloseHandle(handle)
        }
    }

    // Only pay the cost of streaming the file on volumes without a usable change time.
    private fun digest(path: Path): String {
        val md = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        return java.util.HexFormat.of().formatHex(md.digest())
    }
}
