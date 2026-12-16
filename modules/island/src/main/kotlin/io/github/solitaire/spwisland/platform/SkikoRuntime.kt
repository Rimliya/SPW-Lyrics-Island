// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.platform

import com.sun.jna.Platform
import org.jetbrains.skiko.Library
import java.util.Properties

/** Bind SPW's own Skiko before selecting a different ABI for the plugin class loader. */
internal object SkikoRuntime {
    private val binding = SkikoBinding()

    fun load() {
        val loader = SkikoRuntime::class.java.classLoader
        if (!Platform.isWindows() || Library::class.java.classLoader !== loader) {
            Library.load()
            return
        }
        binding.load(System.getProperties(), {
            // The player's renderer can start concurrently. Its Library.load() is idempotent and
            // waits for an in-progress native load in that loader. Do not override the path on failure.
            val host = try {
                Class.forName(Library::class.java.name, false, loader.parent)
            } catch (_: ClassNotFoundException) {
                null // Standalone test and development class paths have no parent Skiko.
            }
            if (host != null) host.getMethod("load").invoke(host.getField("INSTANCE").get(null))
        }, { WindowsNativeResources.skikoDirectory().toString() }) {
            Library.load()
        }
    }
}

/** The library path is process-wide. Only the first plugin load needs a temporary override. */
internal class SkikoBinding {
    private var bound = false

    @Synchronized
    fun load(properties: Properties, bindHost: () -> Unit, directory: () -> String, bindPlugin: () -> Unit) {
        if (bound) return
        bindHost()
        val path = directory()
        val previous = properties.setProperty(KEY, path)
        try {
            bindPlugin()
            bound = true
        } finally {
            // Do not clobber an unrelated property update made while the DLL was loading.
            if (previous == null) properties.remove(KEY, path) else properties.replace(KEY, path, previous)
        }
    }

    private companion object {
        const val KEY = "skiko.library.path"
    }
}
