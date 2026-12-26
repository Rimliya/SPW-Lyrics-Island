// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.platform

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import io.github.solitaire.spwisland.core.SpoutSettings
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.swing.SwingUtilities

/** A queued frame: reusable BGRA pixels, or a renderer that paints straight into the native buffer. */
internal sealed class SpoutFramePayload {
    class Pixels(val data: IntArray) : SpoutFramePayload()
    class Native(val paint: (Pointer, Int, Int) -> Int?) : SpoutFramePayload()
}

/** One native owner thread; one pending frame and at most three reusable pixel arrays. */
internal class SpoutSender(private val report: (Throwable) -> Unit) : AutoCloseable {
    private val lock = Object()
    private var desired: SpoutSettings? = null
    private var generation = 0L
    private var failedGeneration = -1L
    private var closed = false
    private var worker: Thread? = null
    private class Frame(
        val payload: SpoutFramePayload, val generation: Long, val metrics: SpoutMetrics?, val started: Long,
        var queued: Long = System.nanoTime(),
    )
    private val available = ArrayDeque<IntArray>()
    private var allocatedPixelBuffers = 0
    private var pending: Frame? = null
    @Volatile var sentFrames = 0L; private set
    @Volatile var droppedFrames = 0L; private set
    /** A failed native paint keeps the sender alive and asks the caller to fall back to pixel frames. */
    @Volatile var nativeFramesFailed = false; private set

    fun configure(settings: SpoutSettings?) = synchronized(lock) {
        if (closed || desired == settings) return@synchronized
        pending?.let(::drop)
        desired = settings; generation++; available.clear()
        allocatedPixelBuffers = 0
        nativeFramesFailed = false
        if (settings != null) {
            if (worker == null) worker = Thread(::run, "SPW Spout sender").apply { isDaemon = true; start() }
        }
        lock.notifyAll()
    }

    val ready: Boolean get() = synchronized(lock) { !closed && desired != null && generation != failedGeneration }

    fun offer(pixels: IntArray, metrics: SpoutMetrics? = null, started: Long = System.nanoTime()) {
        val frame = synchronized(lock) {
            if (!ready || desired!!.width * desired!!.height != pixels.size) { metrics?.drop(); return }
            // Reclaim a queued (never in-flight) frame before copying. The sender never waits for the EDT.
            pending?.let(::drop)
            val buffer = available.removeFirstOrNull() ?: run {
                if (allocatedPixelBuffers >= 3) { metrics?.drop(); droppedFrames++; return }
                IntArray(pixels.size).also { allocatedPixelBuffers++ }
            }
            Frame(SpoutFramePayload.Pixels(buffer), generation, metrics, started)
        }
        pixels.copyInto((frame.payload as SpoutFramePayload.Pixels).data)
        synchronized(lock) {
            if (closed || generation != frame.generation) { metrics?.drop(); return }
            pending?.let(::drop)
            frame.queued = System.nanoTime()
            pending = frame; lock.notifyAll()
        }
    }

    /** Latest-frame-wins hand-off of a frame that paints itself into the native buffer on the sender thread. */
    fun offerNative(metrics: SpoutMetrics? = null, started: Long = System.nanoTime(), paint: (Pointer, Int, Int) -> Int?) {
        synchronized(lock) {
            if (!ready) { metrics?.drop(); return }
            pending?.let(::drop)
            pending = Frame(SpoutFramePayload.Native(paint), generation, metrics, started)
            lock.notifyAll()
        }
    }

    /** Returns a queued (never in-flight) frame to the pixel pool when it owned one. */
    private fun drop(frame: Frame) {
        pending = null
        droppedFrames++
        frame.metrics?.drop()
        (frame.payload as? SpoutFramePayload.Pixels)?.let { available.add(it.data) }
    }

    private fun run() {
        var api: Bridge? = null
        var handle: Pointer? = null
        var memory: Memory? = null
        var currentGeneration = -1L
        try {
            while (true) {
                val state = synchronized(lock) {
                    while (!closed && generation == currentGeneration && pending == null) lock.wait()
                    if (closed) return
                    Triple(generation, desired, pending.also { pending = null })
                }
                val (version, settings, frame) = state
                try {
                    if (version != currentGeneration) {
                        handle?.let { api!!.spw_spout_destroy(it) }; handle = null
                        memory?.close(); memory = null
                        currentGeneration = version
                        if (settings != null) {
                            if (api == null) api = loadBridge()
                            handle = api.spw_spout_create(settings.name, settings.adapter)
                                ?: error("Spout2 初始化失败：${api.spw_spout_error()}。请检查显卡选择，并重新开关输出。")
                            memory = Memory(settings.width.toLong() * settings.height * 4)
                            println("[SPW Spout] Sender=${api.spw_spout_name(handle)} adapter=${settings.adapter} ${settings.width}x${settings.height} BGRA_PRE")
                        }
                    }
                    if (frame != null && settings != null && handle != null && frame.generation == version) {
                        val paintStart = System.nanoTime()
                        val padding = when (val payload = frame.payload) {
                            is SpoutFramePayload.Pixels -> {
                                memory!!.write(0, payload.data, 0, payload.data.size); 0
                            }
                            is SpoutFramePayload.Native -> try {
                                payload.paint(memory!!, settings.width, settings.height)
                            } catch (error: Throwable) {
                                frame.metrics?.error()
                                synchronized(lock) { if (generation == version) nativeFramesFailed = true }
                                SwingUtilities.invokeLater { if (!synchronized(lock) { closed }) report(error) }
                                null
                            }
                        }
                        if (padding != null) {
                            val uploadStart = System.nanoTime()
                            when (api!!.spw_spout_send_band(handle, memory!!, settings.width, settings.height, padding)) {
                                1 -> {
                                    frame.metrics?.sent(frame.started, frame.queued, paintStart, uploadStart, System.nanoTime())
                                    sentFrames++
                                }
                                2 -> synchronized(lock) {
                                    // Receiver held the shared texture. No new frame was published.
                                    droppedFrames++
                                    frame.metrics?.drop()
                                }
                                else -> error("Spout2 发送失败：${api.spw_spout_error()}。请重新开关输出。")
                            }
                        }
                    }
                } catch (error: Throwable) {
                    handle?.let { api?.spw_spout_destroy(it) }; handle = null
                    memory?.close(); memory = null
                    frame?.metrics?.error()
                    synchronized(lock) {
                        if (generation == version) {
                            failedGeneration = version
                            pending?.let(::drop)
                        }
                    }
                    SwingUtilities.invokeLater { if (!synchronized(lock) { closed }) report(error) }
                } finally {
                    if (frame != null) synchronized(lock) {
                        if (generation == frame.generation && !closed)
                            (frame.payload as? SpoutFramePayload.Pixels)?.let { available.add(it.data) }
                    }
                }
            }
        } finally {
            handle?.let { api?.spw_spout_destroy(it) }; memory?.close()
        }
    }

    override fun close() = synchronized(lock) {
        pending?.let(::drop)
        closed = true; available.clear(); desired = null; lock.notifyAll()
    }

    private interface Bridge : Library {
        fun spw_spout_create(name: String, adapter: Int): Pointer?
        fun spw_spout_send_band(handle: Pointer, pixels: Pointer, width: Int, height: Int, padding: Int): Int
        fun spw_spout_destroy(handle: Pointer)
        fun spw_spout_error(): String
        fun spw_spout_name(handle: Pointer): String
    }

    companion object {
        private val bridge: Bridge by lazy {
            check(Native.POINTER_SIZE == 8) { "Spout2 需要 Windows x64 JVM。" }
            val bytes = SpoutSender::class.java.getResourceAsStream("/native/spw-spout.dll").use { input ->
                checkNotNull(input) { "插件包缺少 native/spw-spout.dll。" }
                input.readBytes()
            }
            val digest = MessageDigest.getInstance("SHA-256")
            val hash = digest.digest(bytes).joinToString("") { "%02x".format(it) }
            val directory = Files.createDirectories(Path.of(System.getProperty("java.io.tmpdir"), "spw-spout-native"))
            // Reuse identical DLLs across runs; loaded Windows DLLs cannot be deleted at JVM shutdown.
            // Loading a copy also keeps the installed plugin directory replaceable during an update.
            val dll = directory.resolve("$hash.dll")
            if (!Files.exists(dll)) {
                val temporary = Files.createTempFile(directory, "extract-", ".tmp")
                try {
                    Files.write(temporary, bytes)
                    try { Files.move(temporary, dll, StandardCopyOption.ATOMIC_MOVE) }
                    catch (error: java.io.IOException) { if (!Files.exists(dll)) throw error }
                } finally { Files.deleteIfExists(temporary) }
            }
            check(digest.digest(Files.readAllBytes(dll)).contentEquals(digest.digest(bytes))) { "Spout2 原生库校验失败。" }
            // Keep the current binary and two previous versions. Another JVM may still hold an old DLL;
            // Windows refuses that deletion, so it is retried at the next load, without affecting output.
            Files.list(directory).use { files ->
                files.filter { it != dll && it.fileName.toString().matches(Regex("[0-9a-f]{64}\\.dll")) }
                    .sorted(compareByDescending { Files.getLastModifiedTime(it).toMillis() })
                    .skip(2).forEach { runCatching { Files.deleteIfExists(it) } }
            }
            Native.load(dll.toAbsolutePath().toString(), Bridge::class.java)
        }
        private fun loadBridge(): Bridge = bridge
    }
}
