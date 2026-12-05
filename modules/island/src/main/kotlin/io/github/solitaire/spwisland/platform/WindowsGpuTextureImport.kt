// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.platform

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.SendChannel
import org.jetbrains.skia.*
import org.jetbrains.skiko.SkiaLayer
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicBoolean

/** Version-bound Skiko 0.156.1 access; no native object layouts or COM pointer offsets. */
internal class WindowsGpuTextureImport(private val layer: SkiaLayer) {
    data class Adapter(val name: String, val priority: Int)
    class BackdropWake(private val job: Job, private val frames: SendChannel<Unit>,
                       private val updateRequested: AtomicBoolean) {
        private val pending = AtomicBoolean()

        fun request(): Boolean {
            if (!job.isActive) return false
            if (!pending.compareAndSet(false, true)) return true
            updateRequested.set(true)
            if (frames.trySend(Unit).isSuccess) return true
            pending.set(false)
            return false
        }

        // One send can already be posted to the EDT while another is buffered in Skiko.
        // Keep one capture wake outstanding until the EDT is ready to take the latest frame.
        fun sampleStarted() { pending.set(false) }
    }

    private data class Access(val driver: Any, val renderer: Any, val lock: Any, val context: Field,
                              val adapter: Adapter)
    private val frameDriverGetter by lazy {
        SkiaLayer::class.java.getMethod("getFrameDriver\$org_jetbrains_skiko_skiko")
    }
    private var access: Access? = null
    private var incompatible = false
    var failure: String? = null
        private set

    private fun find(): Access? {
        if (incompatible) return null
        return try {
            val driver = frameDriverGetter.invoke(layer) ?: return null
            access?.takeIf { it.driver === driver } ?: run {
                val renderer = driver.javaClass.getDeclaredMethod("getRenderer")
                    .apply { isAccessible = true }.invoke(driver)
                val type = renderer.javaClass
                if (type.name != "org.jetbrains.skiko.renderer.Direct3DRenderer") {
                    failure = "当前绘制后端不是 Skiko Direct3D：${type.simpleName}"
                    return null
                }
                val lock = type.getDeclaredField("drawLock").apply { isAccessible = true }.get(renderer)
                val context = type.getDeclaredField("context").apply { isAccessible = true }
                val name = type.getMethod("getAdapterName").invoke(renderer) as String
                Access(driver, renderer, lock, context, Adapter(name, layer.properties.adapterPriority.ordinal))
                    .also { access = it; failure = null }
            }
        } catch (error: Throwable) {
            val cause = error.cause ?: error
            failure = "Skiko 接口访问失败：${cause.javaClass.simpleName}: ${cause.message}"
            incompatible = true
            null
        }
    }

    val adapter: Adapter? get() = find()?.adapter

    /** Skiko still records on the EDT. Capture can post to its conflated queue from the listener. */
    fun backdropWake(): BackdropWake? {
        if (java.lang.Boolean.getBoolean("spw.island.capture.edtRedraw")) return null
        val driver = find()?.driver ?: return null
        return try {
            val scheduler = driver.javaClass.getDeclaredField("scheduler").apply { isAccessible = true }.get(driver)
            if (scheduler.javaClass.name != "org.jetbrains.skiko.renderer.SingleFrameScheduler") return null
            val update = scheduler.javaClass.getDeclaredField("updateRequested").apply { isAccessible = true }
                .get(scheduler) as AtomicBoolean
            val dispatcher = scheduler.javaClass.getDeclaredField("frameDispatcher").apply { isAccessible = true }
                .get(scheduler)
            val job = dispatcher.javaClass.getDeclaredField("job").apply { isAccessible = true }.get(dispatcher) as Job
            @Suppress("UNCHECKED_CAST")
            val channel = dispatcher.javaClass.getDeclaredField("frameChannel").apply { isAccessible = true }
                .get(dispatcher) as SendChannel<Unit>
            // The scheduler records fresh content only when updateRequested is set before the frame arrives.
            BackdropWake(job, channel, update)
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Call only while holding this bridge's draw lock. */
    val context: DirectContext? get() = find()?.let { it.context.get(it.renderer) as? DirectContext }

    fun <T> locked(block: () -> T): T {
        val lock = find()?.lock ?: access?.lock ?: return block()
        return synchronized(lock, block)
    }

    fun image(resource: Long, width: Int, height: Int): Image? {
        val current = find() ?: error("Skiko Direct3D 导入接口不可用")
        return synchronized(current.lock) {
            // Stock Skiko creates its context on the first playback, after the first recording.
            val context = current.context.get(current.renderer) as? DirectContext ?: return@synchronized null
            check(!context.isClosed) { "Skiko Direct3D 上下文已释放" }
            BackendRenderTarget.makeDirect3D(width, height, resource, 87, 1, 1).use { target ->
                checkNotNull(Surface.makeFromBackendRenderTarget(context, target, SurfaceOrigin.TOP_LEFT,
                    SurfaceColorFormat.BGRA_8888, null)) { "Direct3D 共享纹理无法包装为 Skia 表面" }.use { surface ->
                    // A wrapped non-texture RT snapshot is a GPU copy into a Skia-owned image.
                    // Producer allocations are immutable even after this asynchronous copy is queued.
                    surface.makeImageSnapshot()
                }
            }
        }
    }

    fun release(image: Image) = locked { image.close() }
}
