// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui.gpu

import io.github.solitaire.spwisland.diagnostics.IslandLog

import com.sun.jna.Platform
import io.github.solitaire.spwisland.platform.SkikoRuntime
import io.github.solitaire.spwisland.platform.WindowsGpuInput
import io.github.solitaire.spwisland.platform.WindowsDesktopBackdrop
import io.github.solitaire.spwisland.platform.WindowsGaussianBlur
import io.github.solitaire.spwisland.core.desktopBackdrop
import io.github.solitaire.spwisland.platform.WindowsGpuTextureImport
import io.github.solitaire.spwisland.core.IslandBackgroundStyle
import io.github.solitaire.spwisland.core.GlassStatus
import io.github.solitaire.spwisland.ui.IslandSurface
import io.github.solitaire.spwisland.ui.IslandHoverGeometry
import org.jetbrains.skiko.*
import javax.swing.SwingUtilities
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

private const val OVERLAY_CACHE_BYTES = 32L * 1024 * 1024

/** Bound the desktop overlay's Skia cache without changing SPW, other windows or a stricter limit. */
internal fun SkiaLayerProperties.forIslandWindow(onWindows: Boolean): SkiaLayerProperties {
    if (!onWindows || gpuResourceCacheLimit in 0L..OVERLAY_CACHE_BYTES) return this
    return copy(gpuResourceCacheLimit = OVERLAY_CACHE_BYTES)
}

/** Owns the native GPU layer, bounded vector cache and input bridge for one overlay. */
internal class IslandGpuRenderer(private val owner: Window, private val surface: IslandSurface,
                                  private val report: (Throwable) -> Unit) : AutoCloseable {
    private var scene: IslandGpuScene? = null
    private var layer: SkiaLayer? = null
    private var input: IslandGpuInput? = null
    private var nativeInput: WindowsGpuInput? = null
    private class InputRegion(val x: Int, val y: Int, val width: Int, val height: Int,
                              val mask: IslandHoverGeometry.MaskKey,
                              val scaleX: Double, val scaleY: Double)
    private var region: InputRegion? = null
    private var inputSuppressed = false
    private val blur = WindowsGaussianBlur(owner)
    private var backdrop: WindowsDesktopBackdrop? = null
    private var textureImport: WindowsGpuTextureImport? = null
    private val requiredRenderApi = if (Platform.isWindows()) GraphicsApi.DIRECT3D else GraphicsApi.OPENGL
    private var failed = System.getProperty("spw.island.renderer") == "software"
    @Volatile var frames = 0L
        private set
    val active get() = layer != null
    val fallbackRendering get() = failed
    val rendererInfo get() = layer?.renderInfo ?: "Java2D 兼容绘制"
    internal val capturingDesktop get() = backdrop != null
    val flowFailure get() = scene?.flowFailure
    val glassStatus get() = if (surface.island.settings.desktopBackdrop == IslandBackgroundStyle.GAUSSIAN_BLUR)
        blur.status else scene?.glassFailure?.let { GlassStatus("使用经典背景", it, warning = true) } ?: when {
        scene?.glassWaitingForCrop == true -> GlassStatus("等待桌面图像", "等待完整的单屏后景，暂用经典背景。")
        else -> backdrop?.status ?: GlassStatus("等待桌面捕获")
    }
    private val visibility = object : ComponentAdapter() {
        override fun componentHidden(event: ComponentEvent) {
            IslandLog.guard("IslandGpuRenderer", "componentHidden.callback_failed") { if (!owner.isVisible) { blur.close(); backdrop?.close(); backdrop = null } }
        }
    }
    init { owner.addComponentListener(visibility) }

    fun install() {
        if (failed || layer != null || !owner.isDisplayable) return
        try {
            SkikoRuntime.load()
            val painter = IslandGpuScene().also { scene = it }
            val options = SkiaLayerProperties(
                isVsyncEnabled = !Platform.isWindows(),
                isVsyncFramelimitFallbackEnabled = true,
                frameBuffering = FrameBuffering.DOUBLE,
                renderApi = requiredRenderApi,
            )
            val created = SkiaLayer(properties = options.forIslandWindow(Platform.isWindows()))
            layer = created
            val gpu = if (Platform.isWindows()) WindowsGpuTextureImport(created).also { textureImport = it } else null
            created.transparency = true
            created.isFocusable = false
            var previousGeometry: IslandHoverGeometry.Frame? = null
            created.renderDelegate = SkikoRenderDelegate { canvas, _, _, _ ->
                IslandLog.guard("IslandGpuRenderer", "SkikoRenderDelegate.callback_failed") {
                    try {
                        val paint = {
                            IslandLog.guard("IslandGpuRenderer", "SkikoRenderDelegate.callback_failed") {
                                checkRenderApi(created)
                                canvas.clear(0)
                                val scale = owner.graphicsConfiguration.defaultTransform
                                canvas.scoped {
                                    canvas.scale(scale.scaleX.toFloat(), scale.scaleY.toFloat())
                                    val frame = surface.currentGpuFrame() ?: return@guard
                                    canvas.translate(frame.surfaceX.toFloat(), frame.surfaceY.toFloat())
                                    val geometry = frame.hoverGeometry(previousGeometry)
                                    previousGeometry = geometry
                                    val nativeBlur = blur.active && frame.settings.desktopBackdrop == IslandBackgroundStyle.GAUSSIAN_BLUR
                                    painter.paint(canvas, if (nativeBlur) frame.copy(nativeBlur = true) else frame, geometry,
                                        backdrop?.sample(frame.surfaceX, frame.surfaceY,
                                            scale.scaleX.toFloat(), scale.scaleY.toFloat()), gpu?.context)
                                }
                                frames++
                            }
                        }
                        if (gpu != null) surface.duringFrame { gpu.locked(paint) } else paint()
                    } catch (error: Throwable) {
                        IslandLog.failure("IslandGpuRenderer", "caught.error", error)
                        SwingUtilities.invokeLater {
                            IslandLog.guard("IslandGpuRenderer", "invokeLater.callback_failed") {
                                if (layer === created) fallback(error)
                            }
                        }
                    }
                }
            }
            surface.island.releaseBuffers(); surface.island.gpuDrawing = true
            surface.gpuRedraw = ::draw
            surface.add(created); surface.setComponentZOrder(created, 0)
            // Adding the native peer may silently select a different backend.
            checkRenderApi(created)
            resize()
            if (Platform.isWindows()) nativeInput = WindowsGpuInput(owner)
            input = IslandGpuInput(nativeInput?.component ?: created.canvas, surface, ::draw)
        } catch (error: Throwable) {
            IslandLog.failure("IslandGpuRenderer", "caught.error", error); fallback(error) }
    }

    private fun checkRenderApi(current: SkiaLayer) {
        // Skiko's Windows OpenGL transparency requires a different native window setup.
        // This AWT per-pixel alpha window and its input peer require Direct3D composition.
        check(current.renderApi == requiredRenderApi) {
            "词岛透明窗口需要 $requiredRenderApi，实际 GPU 后端为 ${current.renderApi}"
        }
    }

    private fun resize() {
        layer?.let {
            if (it.x != 0 || it.y != 0 || it.width != surface.width || it.height != surface.height)
                it.setBounds(0, 0, surface.width, surface.height)
        }
    }

    fun draw() {
        val current = layer ?: return
        try {
            // Catch runtime backend changes even when no render delegate is invoked.
            checkRenderApi(current)
            resize()
            if (owner.isDisplayable && current.isDisplayable) {
                val settings = surface.island.settings
                val scale = owner.graphicsConfiguration.defaultTransform
                input?.setInteractive(!inputSuppressed && surface.hoverPose.fullyShown)
                val island = surface.island
                val frame = island.frame(surface.hoverPose)
                nativeInput?.let { inputWindow ->
                    val old = region
                    val key = if (old != null && old.x == island.x && old.y == island.y &&
                        old.width == island.width && old.height == island.height && old.mask == frame.maskKey &&
                        old.scaleX == scale.scaleX && old.scaleY == scale.scaleY) old
                    else InputRegion(island.x, island.y, island.width, island.height, frame.maskKey,
                        scale.scaleX, scale.scaleY).also { region = it }
                    inputWindow.update(key, inputSuppressed || settings.clickThrough || settings.autoHideOnHover ||
                        !surface.hoverPose.fullyShown, surface::inputRegion)
                }
                val style = settings.desktopBackdrop.takeIf { Platform.isWindows() && !surface.hoverPose.fullyHidden && owner.isVisible }
                if (style != IslandBackgroundStyle.GAUSSIAN_BLUR) blur.close()
                // Only the refractive lens needs to read desktop pixels.
                if (style == IslandBackgroundStyle.LIQUID_GLASS && !inputSuppressed && scene?.glassFailure == null) {
                    val source = backdrop ?: WindowsDesktopBackdrop(report, textureImport,
                        wakeRenderer = textureImport?.backdropWake()) {
                        try {
                            if (layer === current && owner.isVisible && !inputSuppressed && !surface.hoverPose.fullyHidden &&
                                scene?.glassFailure == null &&
                                surface.island.settings.desktopBackdrop == IslandBackgroundStyle.LIQUID_GLASS)
                                current.needRender()
                        } catch (error: Throwable) {
                            IslandLog.failure("IslandGpuRenderer", "caught.error", error); fallback(error) }
                    }.also { backdrop = it }
                    // Capture the visible animated contour, not the much larger reserved backing canvas.
                    // 32 physical pixel tiles keep small layout changes from constantly resizing readback buffers.
                    val bounds = frame.shape.bounds2D
                    val padding = IslandGlassShaders.CAPTURE_PADDING
                    val left = (kotlin.math.floor((surface.island.x + bounds.minX - padding) * scale.scaleX / 32) * 32).toInt()
                    val top = (kotlin.math.floor((surface.island.y + bounds.minY - padding) * scale.scaleY / 32) * 32).toInt()
                    val right = (kotlin.math.ceil((surface.island.x + bounds.maxX + padding) * scale.scaleX / 32) * 32).toInt()
                    val bottom = (kotlin.math.ceil((surface.island.y + bounds.maxY + padding) * scale.scaleY / 32) * 32).toInt()
                    source.request(owner, nativeInput?.captureWindow, left, top, right - left, bottom - top)
                } else {
                    backdrop?.close(); backdrop = null
                    if (style == IslandBackgroundStyle.GAUSSIAN_BLUR) {
                        blur.update(frame.shape, surface.island.x, surface.island.y,
                            scale.scaleX.toFloat(), scale.scaleY.toFloat(), frame.opacity.toFloat())
                    }
                }
                current.needRender()
            }
        } catch (error: Throwable) {
            IslandLog.failure("IslandGpuRenderer", "caught.error", error); fallback(error) }
    }

    private fun fallback(error: Throwable) {
        if (failed) return
        failed = true
        release()
        surface.island.prepareBuffers(owner.graphicsConfiguration.defaultTransform)
        surface.revalidate()
        surface.repaint()
        report(IllegalStateException("词岛 GPU 绘制不可用，已切换兼容绘制", error))
    }

    fun release() {
        blur.close()
        val closeResources = {
            backdrop?.close(); backdrop = null
            scene?.close(); scene = null
        }
        textureImport?.locked(closeResources) ?: closeResources()
        input?.close(); input = null
        nativeInput?.close(); nativeInput = null
        val previous = layer
        layer = null; surface.gpuRedraw = null; surface.island.gpuDrawing = false
        previous?.let { if (it.isDisplayable && it.parent != null) surface.remove(it)
            else { if (it.parent != null) surface.remove(it); it.detach() } }
        textureImport = null
    }

    /** Suspend input and desktop capture before the policy collapse paints its last frame. */
    fun suppressInput(value: Boolean) {
        if (inputSuppressed == value) return
        inputSuppressed = value
        if (value) {
            input?.setInteractive(false)
            nativeInput?.hide()
            backdrop?.close()
            backdrop = null
        }
    }

    override fun close() { owner.removeComponentListener(visibility); release() }
}
