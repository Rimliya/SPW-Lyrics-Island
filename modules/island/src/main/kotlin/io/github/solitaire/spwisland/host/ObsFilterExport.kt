// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.host

import com.xuncorp.spw.workshop.api.WorkshopApi
import io.github.solitaire.spwisland.diagnostics.DiagnosticExport
import io.github.solitaire.spwisland.diagnostics.IslandLog
import io.github.solitaire.spwisland.platform.WindowsApplicationData
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW

/** OBS reloads the script by absolute path. Never overwrite an earlier export or a user's edits. */
internal object ObsFilterExport {
    fun open() {
        IslandLog.thread("SPW Island OBS filter") {
            IslandLog.attempt("spout", "export_filter.failed") {
                val root = WindowsApplicationData.local().resolve("spw-lyrics-island")
                DiagnosticExport.open(extract(root))
            }.onFailure { error ->
                IslandLog.attempt("spout", "toast.failed") {
                    WorkshopApi.ui.toast("无法打开 OBS 脚本目录，${error.message}", WorkshopApi.Ui.ToastType.Error)
                }
            }
        }.start()
    }

    @Synchronized
    internal fun extract(root: Path): Path {
        val files = listOf("SPW-Spout-Scene.lua", "README.md").associateWith { name ->
            checkNotNull(javaClass.getResourceAsStream("/obs/$name")) { "缺少配套文件 $name" }
                .use { it.readBytes() }
        }
        Files.createDirectories(root)
        check(Files.isDirectory(root, NOFOLLOW_LINKS)) { "请选择常规本地目录" }
        for (index in 1..100) {
            val folder = root.resolve(if (index == 1) "obs" else "obs-$index")
            try {
                Files.createDirectory(folder)
            } catch (_: FileAlreadyExistsException) {
                if (Files.isDirectory(folder, NOFOLLOW_LINKS) && files.all { (name, data) ->
                        val path = folder.resolve(name)
                        Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) == data.size.toLong() &&
                            Files.readAllBytes(path).contentEquals(data)
                    }) return folder
                continue
            }
            for ((name, data) in files) Files.write(folder.resolve(name), data, CREATE_NEW)
            return folder
        }
        error("请检查并整理已有的 OBS 导出目录 $root")
    }
}
