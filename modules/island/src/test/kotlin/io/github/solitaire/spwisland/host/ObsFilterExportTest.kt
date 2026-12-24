// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.host

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class ObsFilterExportTest {
    @Test fun repeatedExportReusesIdenticalFiles(@TempDir root: Path) {
        val dir = ObsFilterExport.extract(root.resolve("测试目录"))
        val script = dir.resolve("SPW-Spout-Scene.lua")
        val stamp = Files.getLastModifiedTime(script)
        assertEquals(dir, ObsFilterExport.extract(dir.parent))
        assertEquals(stamp, Files.getLastModifiedTime(script))
        assertContains(Files.readString(script), "spw_spout_scene_v1")
        assertContains(Files.readString(dir.resolve("README.md")), "SPW-Spout-Scene.lua")
    }

    @Test fun keepExistingScriptAndExportFreshCopy(@TempDir root: Path) {
        val old = ObsFilterExport.extract(root).resolve("SPW-Spout-Scene.lua")
        val original = Files.readAllBytes(old)
        val edited = original.clone().apply { this[0] = 32 }
        Files.write(old, edited)
        val fresh = ObsFilterExport.extract(root)
        assertNotEquals(old.parent, fresh)
        assertContentEquals(edited, Files.readAllBytes(old))
        assertContentEquals(original, Files.readAllBytes(fresh.resolve(old.fileName)))
        assertEquals(fresh, ObsFilterExport.extract(root))
    }

    @Test fun skipsUnrelatedPathsAndIncompleteExports(@TempDir root: Path) {
        Files.writeString(root.resolve("obs"), "untouched")
        Files.createDirectory(root.resolve("obs-2"))
        val dest = ObsFilterExport.extract(root)
        assertEquals(root.resolve("obs-3"), dest)
        assertEquals("untouched", Files.readString(root.resolve("obs")))
        assertFalse(Files.exists(root.resolve("obs-2/README.md")))
    }
}
