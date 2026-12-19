// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.diagnostics.IslandLog

import com.sun.jna.Platform
import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.platform.WindowsOverlay
import io.github.solitaire.spwisland.platform.WindowsSystemUi
import io.github.solitaire.spwisland.platform.X11InputRegion
import io.github.solitaire.spwisland.platform.LinuxGlobalPointer
import java.awt.*
import java.awt.event.*
import javax.swing.*
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt
import io.github.solitaire.spwisland.ui.gpu.IslandGpuRenderer

private fun overlayGraphicsConfiguration(): GraphicsConfiguration {
    val device = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
    return if (Platform.isLinux()) {
        device.configurations.firstOrNull(GraphicsConfiguration::isTranslucencyCapable)
            ?: device.defaultConfiguration
    } else device.defaultConfiguration
}

/** Owns only window lifecycle, placement and presentation animation. Must live on the EDT. */
class IslandWindow(private val timeline: PlaybackSource, private val store: SettingsStore,
                   actions: PlaybackActions, private val report: (Throwable) -> Unit,
                   private val spectrum: () -> FloatArray = { FloatArray(4) },
                   private val spectrumFallback: () -> Boolean = { false },
                   private val spectrumStatus: () -> String = { "" },
                   private val menuActions: IslandMenuActions? = null,
                   setSpectrumEnabled: (Boolean) -> Unit = {}) : AutoCloseable {
    private val spectrumCapture = WindowSpectrumCapture(setSpectrumEnabled)
    companion object {
        private const val HOVER_MARGIN = 18
        private const val STARTUP_RECOVERY_WINDOW_NS = 30_000_000_000L
        private const val PRESENTATION_RETRY_DELAY_NS = 1_500_000_000L
        private const val MAX_PRESENTATION_RECOVERIES = 2
    }
    // A persistent overlay is a frame, not an AWT popup (SunAwtWindow).
    // Give it a distinct native role from tray menus and tooltips.
    private val window = BufferedIslandWindow(overlayGraphicsConfiguration()).apply {
        isUndecorated = true
        defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        name = ApplicationIdentity.NAME
        title = ApplicationIdentity.NAME
        iconImage = ApplicationIdentity.icon
        // GNOME/Mutter can throttle an application's utility surfaces together with its
        // obscured main window. Keep the Linux overlay an independent normal top-level.
        type = if (Platform.isLinux()) Window.Type.NORMAL else Window.Type.UTILITY
        isAlwaysOnTop = true
        focusableWindowState = false; isAutoRequestFocus = false
        background = Color(0, 0, 0, 0)
        rootPane.isOpaque = false
        rootPane.isDoubleBuffered = false
        layeredPane.isOpaque = false
    }
    private val panel = IslandPanel(actions, report)
    // Independent OBS output: its own collapsed panel, unaffected by desktop visibility or hover state.
    private val spout = if (Platform.isWindows()) SpoutOutput(report) else null
    private val surface = IslandSurface(panel)
    private val systemUi = if (Platform.isWindows()) {
        IslandLog.attempt("IslandWindow", "system_ui.initialize_failed") {
            WindowsSystemUi {
                SwingUtilities.invokeLater {
                    IslandLog.guard("IslandWindow", "system_ui.changed") { if (!closed) tick() }
                }
            }
        }.onFailure(report).getOrNull()
    } else null
    private val renderer = IslandGpuRenderer(window, surface, report)
    private val activeLyrics = ActiveLyrics()
    private val hoverVisibility = IslandHoverVisibility()
    private val expandedMotion = IslandExpandedMotion()
    private val native = WindowsOverlay()
    private val inputRegion = if (Platform.isLinux() && Toolkit.getDefaultToolkit().javaClass.name.contains("XToolkit"))
        IslandLog.attempt("IslandWindow", "overlayGraphicsConfiguration.attempt1") { X11InputRegion() }.onFailure(report).getOrNull() else null
    private val pointerPresence = if (Platform.isLinux()) IslandPointerPresence(window) else null
    private val globalPointer = if (Platform.isLinux()) LinuxGlobalPointer() else null
    private val stableTranslucentCanvas = Platform.isWindows() || window.graphicsConfiguration.isTranslucencyCapable
    private val menu = IslandMenu(store, report, window, menuActions) {
        IslandRuntimeStatus.describe(store.read(), timeline.snapshot(), window.isVisible,
            surface.hoverPose.reveal < .01, fullscreen, inputRegion != null || native.supportsClickThrough && nativeAvailable,
            if (globalPointer != null) globalPointer.location() != null else
                IslandLog.attempt("IslandWindow", "overlayGraphicsConfiguration.attempt2") { MouseInfo.getPointerInfo() != null }.getOrDefault(false),
            globalPointer?.status.orEmpty(), spectrumFallback(), spectrumStatus(),
            renderer.active, renderer.fallbackRendering, renderer.glassStatus, renderer.flowFailure)
    }
    private var settings = store.read()
    private var nativeAvailable = true
    private var clickThroughApplied: Boolean? = null
    @Volatile private var closed = false
    private var fullscreen = false
    private var nextScreenCheck = 0L
    private var nextTopmostCheck = 0L
    private var startupVisibleAt = 0L
    private var nextPresentationRecovery = 0L
    private var presentationRecoveries = 0
    private var fullscreenHidden = false
    private var topmostAvailable = true
    private var lastFrame = System.nanoTime()
    private var lastLines: List<LyricLine> = emptyList()
    private var previousSnapshot: PlaybackSnapshot? = null
    private var width = 280.0
    private var height = 58.0
    private var hoverActive = false
    private var frameFailed = false

    private val canvasCapacity = IslandCanvasCapacity()
    private var buffersReleased = false
    private var dragTopLeft: Point? = null
    private var dragAnchor: IslandAnchor? = null
    private var press: Point? = null
    private var dragOrigin: Point? = null
    private var dragging = false
    private var placementAnchor = settings.positionAnchor ?: IslandAnchor.TOP_CENTER
    private val frameClock = IslandFrameClock()
    private val diagnostics = WindowDiagnostics()
    private var frameInterval by surface::frameBudgetNs
    private val frameScheduler = IslandFrameScheduler(report) { dispatchFrame() }

    init {
        check(SwingUtilities.isEventDispatchThread())
        window.contentPane = surface
        window.setSize(width.toInt(), height.toInt())
        val interaction = object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) = wakeForInput()
            override fun mouseExited(e: MouseEvent) = wakeForInput()
            override fun mousePressed(e: MouseEvent) = wakeForInput()
            override fun mouseWheelMoved(e: MouseWheelEvent) = wakeForInput()
        }
        panel.addMouseListener(interaction)
        panel.progress.addMouseListener(interaction)
        panel.queue.addMouseListener(interaction)
        panel.addMouseWheelListener(interaction)
        panel.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                IslandLog.guard("IslandWindow", "mousePressed.callback_failed") {
                    if (!Platform.isLinux() && e.isPopupTrigger) menu.popup(panel, e.x, e.y)
                    if (panel.hoverSettled && SwingUtilities.isLeftMouseButton(e) && !settings.clickThrough && !settings.autoHideOnHover) {
                        press = e.locationOnScreen
                        dragOrigin = mainOnScreen().location
                        dragAnchor = placementAnchor
                        frameInterval = displayFrameInterval(window.graphicsConfiguration.device, settings.performance)
                    }
                }
            }
            override fun mouseReleased(e: MouseEvent) {
                IslandLog.guard("IslandWindow", "mouseReleased.callback_failed") {
                    if (!Platform.isLinux() && e.isPopupTrigger) menu.popup(panel, e.x, e.y)
                    if (dragging && panel.hoverSettled) {
                        val topLeft = dragTopLeft ?: mainOnScreen().location
                        val current = Rectangle(topLeft.x, topLeft.y, panel.mainBounds.width, panel.mainBounds.height)
                        val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
                        val device = devices.find { it.defaultConfiguration.bounds.contains(current.centerPoint()) }
                            ?: window.graphicsConfiguration.device
                        val workArea = IslandPlacement.workArea(device.defaultConfiguration)
                        if (settings.notch) current.y = workArea.y
                        val automatic = IslandPlacement.automaticAnchor(workArea, current, settings.notch)
                        val point = IslandPlacement.anchorPoint(current, automatic)
                        try {
                            store.savePosition(device.iDstring, point.x, point.y, automatic)
                            settings = store.read()
                        }
                        catch (error: Exception) {
                            IslandLog.failure("IslandWindow", "caught.error", error); report(error) }
                    }
                    dragging = false; press = null; dragOrigin = null; dragTopLeft = null; dragAnchor = null
                }
            }
            override fun mouseClicked(e: MouseEvent) {
                IslandLog.guard("IslandWindow", "mouseClicked.callback_failed") { if (panel.hoverSettled && e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) actions.toggle() }
            }
        })
        panel.addMouseMotionListener(object : MouseMotionAdapter() {
            override fun mouseDragged(e: MouseEvent) {
                IslandLog.guard("IslandWindow", "mouseDragged.callback_failed") {
                    if (!panel.hoverSettled) return
                    val start = press ?: return
                    val origin = dragOrigin ?: return
                    val current = e.locationOnScreen
                    if (start.distance(current) < 4 && !dragging) return
                    dragging = true
                    val candidate = Rectangle(origin.x + current.x - start.x, origin.y + current.y - start.y,
                        panel.mainBounds.width, panel.mainBounds.height)
                    val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
                    val device = devices.find { it.defaultConfiguration.bounds.contains(current) }
                        ?: window.graphicsConfiguration.device
                    val snapped = IslandPlacement.snapDrag(
                        IslandPlacement.workArea(device.defaultConfiguration), candidate, notch = settings.notch)
                    dragTopLeft = snapped.topLeft
                    dragAnchor = snapped.anchor
                }
            }
        })
        // Allocate a native peer while hidden, so full-screen checks also work before first show.
        window.addNotify()
        if (settings.enabled) renderer.install()
        window.gpuRendering = renderer.active
        try { menu.installTray() } catch (error: Exception) {
            IslandLog.failure("IslandWindow", "caught.error", error); report(error) }
        tick(); scheduleNextFrame()
    }
    fun reload() {
        if (closed) return
        settings = store.read()
        // Settings notifications may arrive repeatedly while the mouse button is held.
        // Keep the in-progress gesture until release commits its position.
        if (!dragging) { dragTopLeft = null; dragAnchor = null }
        nextScreenCheck = 0
        tick(); scheduleNextFrame()
    }
    fun about() = menu.about()
    internal val presentedFrames: Long get() = renderer.frames + surface.presentedFrames

    private fun displayFrameInterval(device: GraphicsDevice, profile: PerformanceProfile): Long =
        frameScheduler.interval(device, profile, renderer.active && settings.desktopBackdrop != null)

    private fun wakeForInput() {
        if (closed || !settings.performance.preciseFrameTiming ||
            frameInterval != IslandFrameScheduler.PAUSED_INTERVAL_NS) return
        frameInterval = displayFrameInterval(window.graphicsConfiguration.device, settings.performance)
        frameScheduler.schedule(System.nanoTime(), 0L, precise = false)
    }

    private fun tick() {
        tickDesktop()
        if (!closed) spout?.nextDelayMs()?.let { frameInterval = minOf(frameInterval, it * 1_000_000L) }
    }

    private fun tickDesktop() {
        if (closed) return
        // Local optimistic edits must take effect even before the next host notification.
        settings = store.read()
        val now = System.nanoTime()
        frameClock.frameStarted(now)
        val pacingInterval = displayFrameInterval(window.graphicsConfiguration.device, settings.performance)
        frameClock.earlyDeliveryDelay(now, pacingInterval)?.let {
            frameInterval = it
            return
        }
        val controlsBlocked = menu.aboutVisible
        pointerPresence?.setSuppressed(controlsBlocked)
        val dt = ((now - lastFrame) / 1_000_000_000.0).coerceIn(0.0, .1)
        lastFrame = now
        val performance = settings.performance
        systemUi?.update(settings.enabled, performance)
        diagnostics.tick(performance)
        val clickThrough = (settings.clickThrough || settings.autoHideOnHover) &&
            (native.supportsClickThrough || inputRegion != null)
        val snap = timeline.snapshot()
        val systemHidden = systemUi?.hiddenReason
        if (settings.enabled && nativeAvailable && now >= nextScreenCheck) {
            try { fullscreen = settings.hideFullscreen && native.foregroundIsFullscreen(window) }
            catch (error: Exception) {
                IslandLog.failure("IslandWindow", "caught.error", error); nativeAvailable = false; fullscreen = false; report(error) }
            nextScreenCheck = now + performance.screenCheckIntervalNs
        }
        val paused = settings.hidePaused && !snap.playing
        val showContent = !paused && systemHidden == null
        val visible = settings.enabled && (!settings.hideFullscreen || !fullscreen) &&
            hoverVisibility.shouldRender(showContent, window.isVisible, performance.animateLayout)
        if (!showContent) {
            panel.cancelInteractions()
            dragging = false; press = null; dragOrigin = null; dragTopLeft = null; dragAnchor = null
            hoverActive = false
        }
        renderer.suppressInput(!showContent)
        globalPointer?.setEnabled(clickThrough && settings.autoHideOnHover && visible && showContent)
        spectrumCapture.update(settings, snap.playing,
            if (visible && showContent) surface.hoverPose else IslandHoverMotion.Pose.HIDDEN, now)
        val levels = if (!snap.playing || !settings.showsSpectrum) FloatArray(4)
            else when (performance.spectrumMode) {
                SpectrumMode.LIVE -> if (spectrumFallback()) SyntheticSpectrum.levels(snap.positionMs) else spectrum()
                SpectrumMode.SYNTHETIC -> SyntheticSpectrum.levels(snap.positionMs)
            }
        // Before the desktop visibility early return: hidden, paused or full-screen policies do not stop OBS output.
        spout?.tick(settings, snap, levels, now)
        if (!visible) {
            panel.expanded = false
            panel.hoverSettled = false
            panel.cancelInteractions()
            // Avoid changing the native bounds or painting while the transparent peer is hidden.
            if (window.isVisible) window.isVisible = false
            if (!settings.enabled && !buffersReleased) {
                panel.releaseBuffers(); window.releaseFrame()
                renderer.release(); window.gpuRendering = false
                canvasCapacity.reset()
                buffersReleased = true
            }
            surface.hoverPose = IslandHoverMotion.Pose.HIDDEN
            surface.clearGpuFrame()
            // Keep a paused reveal at zero so playback resumes through the same motion.
            // Other policies retain their immediate native hide/show behavior.
            hoverVisibility.update(false, null, Rectangle(), dt, true, settings.notch, show = showContent)
            hoverActive = false
            pointerPresence?.reset()
            nextTopmostCheck = 0
            frameInterval = 200_000_000L
            fullscreenHidden = settings.enabled && settings.hideFullscreen && fullscreen
            diagnostics.sample(window, when {
                !settings.enabled -> "disabled"
                systemHidden != null -> systemHidden
                settings.hidePaused && !snap.playing -> "paused"
                else -> "fullscreen"
            }, performance, presentedFrames, renderer.rendererInfo)
            return
        }
        buffersReleased = false
        panel.settings = settings; panel.snapshot = snap
        renderer.install(); window.gpuRendering = renderer.active

        panel.updateSpectrum(levels, dt)

        val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
        val draggedScreen = dragTopLeft?.let { point ->
            val center = Point(point.x + width.roundToInt() / 2, point.y + height.roundToInt() / 2)
            devices.find { it.defaultConfiguration.bounds.contains(center) }
        }
        val device = draggedScreen ?: devices.find { it.iDstring == settings.screen } ?:
            GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
        val screen = IslandPlacement.workArea(device.defaultConfiguration)
        val mouse = if (globalPointer != null) {
            if (clickThrough && settings.autoHideOnHover) globalPointer.location() else null
        }
            else IslandLog.attempt("IslandWindow", "tick.attempt3") { MouseInfo.getPointerInfo()?.location }.getOrNull()
        if (showContent && hoverVisibility.canIdle(clickThrough && settings.autoHideOnHover, mouse)) {
            // OBS was serviced before the visibility check. Keep polling for pointer exit.
            frameInterval = performance.hiddenPointerIntervalNs
            return
        }
        hoverActive = when {
            !showContent || controlsBlocked || !window.isVisible || clickThrough -> { pointerPresence?.reset(); false }
            pointerPresence != null -> pointerPresence.active(now)
            mouse == null -> false
            else -> {
                val x = mouse.x - window.x - panel.x
                val y = mouse.y - window.y - panel.y
                if (hoverActive) panel.controlIsland?.retainsHover(x, y, HOVER_MARGIN)
                    ?: Rectangle(panel.mainBounds).apply { grow(HOVER_MARGIN, HOVER_MARGIN) }.contains(x, y)
                else panel.contains(x, y)
            }
        }
        panel.expanded = showContent && surface.hoverPose.fullyShown && !controlsBlocked && !clickThrough &&
            (dragging || panel.draggingControl || hoverActive)
        val visibleLines = activeLyrics.select(snap, settings.experimentalMultiLine)
        if (visibleLines != lastLines || snap.track != previousSnapshot?.track) {
            panel.outgoing = previousSnapshot?.takeIf { it.track == snap.track }
            panel.transition = 0.0; lastLines = visibleLines
        }
        previousSnapshot = snap
        panel.transition = if (performance.animateLayout) {
            (panel.transition + dt / .65).coerceAtMost(1.0)
        } else 1.0
        panel.prepareLyrics(visibleLines)
        val desired = panel.desiredSize(screen.width)
        val instantLayout = !performance.animateLayout
        val factor = if (instantLayout) 1.0 else 1 - kotlin.math.exp(-dt * 15)
        val queueReveal = panel.updateQueue(dt, instantLayout)
        // Rejoin the list to the control edge before retracting the controls into the lyrics.
        val expansion = expandedMotion.update(panel.expanded || queueReveal > 0, dt, instantLayout, settings.notch)
        panel.controlsAnimating = expandedMotion.animating || panel.queueAnimating
        width += (desired.width - width) * factor
        height += (desired.height - height) * factor
        if (abs(width - desired.width) < .01) width = desired.width.toDouble()
        if (abs(height - desired.height) < .01) height = desired.height.toDouble()
        panel.animatedWidth = width
        panel.animatedHeight = height
        val currentWidth = width.roundToInt()
        val currentHeight = height.roundToInt()
        val position = anchoredPosition(screen, device.iDstring, currentWidth, currentHeight)
        placementAnchor = position.second
        panel.anchor = placementAnchor
        val main = IslandPlacement.bounds(screen, position.first,
            currentWidth, currentHeight, placementAnchor)
        val hoverRegion = java.awt.geom.AffineTransform.getTranslateInstance(
            main.x.toDouble(), main.y.toDouble()
        ).createTransformedShape(IslandGeometry.silhouette(main.width, main.height, settings.shape,
            settings.cornerRoundness, settings.squircle))
        surface.hoverPose = hoverVisibility.update(
            clickThrough && settings.autoHideOnHover, mouse, hoverRegion, dt,
            !performance.animateLayout, settings.notch, show = showContent)
        val controls = ControlIsland.place(screen, main, placementAnchor.vertical, settings.maxWidth,
            expansion * surface.hoverPose.reveal.coerceIn(0.0, 1.0), queueReveal)
        panel.controlIsland = controls
        val islandBounds = if (controls == null) main else Rectangle(
            main.x - controls.main.x, main.y - controls.main.y, controls.panelWidth, controls.panelHeight)
        val hoverPadding = IslandHoverGeometry.padding(currentWidth, currentHeight, settings.notch)
        val presentationBounds = Rectangle(islandBounds.x - hoverPadding.left, islandBounds.y - hoverPadding.top,
            islandBounds.width + hoverPadding.left + hoverPadding.right,
            islandBounds.height + hoverPadding.top + hoverPadding.bottom).intersection(screen)
        val targetCanvasHeight = maxOf(currentHeight, desired.height, panel.reservedContentHeight,
            settings.fontSize * 4 + ControlIsland.EXTENT + 60)
        val canvasPadding = IslandHoverGeometry.padding(maxOf(settings.maxWidth, currentWidth), targetCanvasHeight, settings.notch)
        val previousCanvasWidth = canvasCapacity.width
        val previousCanvasHeight = canvasCapacity.height
        canvasCapacity.update(
            maxOf(settings.maxWidth + canvasPadding.left + canvasPadding.right, presentationBounds.width),
            maxOf(targetCanvasHeight + canvasPadding.top + canvasPadding.bottom, presentationBounds.height), now,
            settled = !dragging && !panel.draggingControl && !panel.controlsAnimating && panel.transition >= 1.0 &&
                abs(width - desired.width) < 1.0 && abs(height - desired.height) < 1.0)
        if (canvasCapacity.width < previousCanvasWidth || canvasCapacity.height < previousCanvasHeight) {
            panel.releaseBuffers()
            window.releaseFrame()
        }
        surface.renderCapacity.setSize(canvasCapacity.width, canvasCapacity.height)
        val preferredCanvas = IslandPlacement.bounds(screen, IslandPlacement.anchorPoint(presentationBounds, placementAnchor),
            canvasCapacity.width, canvasCapacity.height, placementAnchor)
        val bounds = if (stableTranslucentCanvas) {
            IslandPlacement.stableCanvasBounds(screen, presentationBounds, preferredCanvas, window.bounds)
        } else presentationBounds
        val resized = window.width != bounds.width || window.height != bounds.height
        if (window.bounds != bounds) window.bounds = bounds
        if (resized) window.validate()
        surface.setSize(bounds.width, bounds.height)
        panel.setBounds(islandBounds.x - bounds.x, islandBounds.y - bounds.y, islandBounds.width, islandBounds.height)
        panel.prepareBuffers(window.graphicsConfiguration.defaultTransform)
        panel.hoverSettled = surface.hoverPose.fullyShown
        panel.updateProgressTransition(dt)
        panel.doLayout()
        val inputClickThrough = clickThrough || !surface.hoverPose.fullyShown
        inputRegion?.let { input ->
            val scale = window.graphicsConfiguration.defaultTransform
            val shape = if (inputClickThrough) Rectangle() else scale.createTransformedShape(surface.inputRegion())
            input.update(window, shape, listOf(panel.bounds, panel.frame(surface.hoverPose).maskKey,
                placementAnchor, scale.scaleX, scale.scaleY, inputClickThrough))
        }
        if (!window.isVisible) {
            window.isVisible = true
            if (startupVisibleAt == 0L) startupVisibleAt = now
            nextTopmostCheck = 0
        }
        if (fullscreenHidden) {
            // The fullscreen hide path can leave the native peer stale. Reproduce the
            // settings/tray recovery once when the overlay becomes visible again.
            fullscreenHidden = false
            window.isVisible = false
            window.isVisible = true
            nextTopmostCheck = 0
            surface.repaint()
        }
        if (now >= nextTopmostCheck) {
            val wasAvailable = topmostAvailable
            try {
                topmostAvailable = native.reinforceTopmost(window, performance.topmostRefreshIntervalNs)
            } catch (error: Exception) {
                IslandLog.failure("IslandWindow", "topmost.failed", error)
                topmostAvailable = false
                if (wasAvailable) report(error)
            }
            if (!wasAvailable && topmostAvailable) IslandLog.event("window", "topmost.recovered")
            nextTopmostCheck = now + if (topmostAvailable) performance.topmostCheckIntervalNs
                else performance.topmostRetryIntervalNs
        }
        if (nativeAvailable && clickThroughApplied != inputClickThrough) {
            try { native.clickThrough(window, inputClickThrough); clickThroughApplied = inputClickThrough }
            catch (error: Exception) {
                IslandLog.failure("IslandWindow", "caught.error", error); nativeAvailable = false; report(error) }
        }
        if (renderer.active) {
            surface.publishGpuFrame(panel.gpuFrame(surface.hoverPose, panel.x, panel.y))
            renderer.draw()
        } else if (Platform.isLinux()) {
            // The isolated Linux JVM uses XRender, and publishes one complete buffered frame.
            // Never clear the on-screen drawable or reshape it during layout animation.
            window.graphics?.let { graphics ->
                try { window.paint(graphics) } finally { graphics.dispose() }
            }
        } else surface.repaint()
        val health = diagnostics.sample(window, when {
            paused -> "pausing"
            settings.autoHideOnHover && surface.hoverPose.reveal < .01 -> "hover_hidden"
            else -> "visible"
        },
            performance, presentedFrames, renderer.rendererInfo,
            nativeAvailable && native.supportsClickThrough || inputRegion != null, topmostAvailable,
            if (settings.autoHideOnHover && clickThrough) mouse != null else null)
        if (health != null) recoverPresentationIfNeeded(health, now)
        val displayInterval = displayFrameInterval(device, performance)
        frameInterval = when {
            press != null || panel.draggingControl || !performance.animateLayout -> displayInterval
            hoverVisibility.animating || panel.controlsAnimating || panel.progressAnimating -> displayInterval
            !snap.playing && panel.transition >= 1 && width == desired.width.toDouble() && height == desired.height.toDouble() ->
                maxOf(displayInterval, IslandFrameScheduler.PAUSED_INTERVAL_NS)
            else -> displayInterval
        }
    }

    /**
     * Startup-only presentation repair. First try a native topmost transition; if the
     * compositor still reports the window as missing/not topmost, rebuild the display layer
     * exactly once more without ever changing the persisted enabled setting.
     */
    private fun recoverPresentationIfNeeded(health: WindowHealth, now: Long) {
        if (closed || !settings.enabled || startupVisibleAt == 0L ||
            now - startupVisibleAt > STARTUP_RECOVERY_WINDOW_NS ||
            now < nextPresentationRecovery || presentationRecoveries >= MAX_PRESENTATION_RECOVERIES) return
        var stage = when (health) {
            WindowHealth.TOPMOST_MISSING -> if (presentationRecoveries == 0) "topmost" else "rebuild"
            WindowHealth.NATIVE_INVISIBLE, WindowHealth.AWT_HIDDEN, WindowHealth.PEER_MISSING -> "rebuild"
            else -> return
        }
        presentationRecoveries++
        nextPresentationRecovery = now + PRESENTATION_RETRY_DELAY_NS
        IslandLog.event("window", "presentation_recovery.started", mapOf(
            "stage" to stage, "reason" to health.name, "attempt" to presentationRecoveries))
        if (stage == "topmost") {
            try {
                native.forceTopmost(window)
                topmostAvailable = true
                nextTopmostCheck = 0
                surface.repaint()
                if (renderer.active) {
                    surface.publishGpuFrame(panel.gpuFrame(surface.hoverPose, panel.x, panel.y))
                    renderer.draw()
                }
            } catch (error: Exception) {
                IslandLog.failure("window", "presentation_recovery.topmost_failed", error)
                stage = "rebuild"
                rebuildPresentation("topmost_failed")
            }
        } else {
            rebuildPresentation(health.name)
        }
        IslandLog.event("window", "presentation_recovery.completed", mapOf(
            "stage" to stage, "reason" to health.name, "attempt" to presentationRecoveries))
    }

    /** Internal equivalent of toggling the desktop island off and on, without changing config. */
    private fun rebuildPresentation(reason: String) {
        panel.expanded = false
        panel.hoverSettled = false
        panel.cancelInteractions()
        if (window.isVisible) window.isVisible = false
        panel.releaseBuffers()
        window.releaseFrame()
        renderer.release()
        window.gpuRendering = false
        canvasCapacity.reset()
        buffersReleased = true
        surface.hoverPose = IslandHoverMotion.Pose.HIDDEN
        surface.clearGpuFrame()
        hoverActive = false
        clickThroughApplied = null
        nextScreenCheck = 0
        nextTopmostCheck = 0
        frameInterval = 200_000_000L
        surface.repaint()
        IslandLog.event("window", "presentation_rebuild", mapOf("reason" to reason))
    }

    /** Keep one outstanding frame and avoid adding rendering time to the target interval. */
    private fun scheduleNextFrame() {
        if (closed) return
        val precise = surface.preciseFrameTiming && Platform.isWindows() && window.isVisible
        val now = System.nanoTime()
        val delay = frameScheduler.schedule(frameClock.started, frameInterval, precise, now)
        frameClock.scheduled(now, frameInterval, precise, delay)
    }

    private fun dispatchFrame() {
        if (closed) return
        try {
            surface.duringFrame { tick() }
            if (frameFailed) {
                frameFailed = false
                IslandLog.event("window", "frame_tick.recovered")
            }
        } catch (error: Throwable) {
            IslandLog.failure("IslandWindow", "frame_tick.failed", error)
            frameFailed = true
            frameInterval = settings.performance.diagnosticSampleIntervalNs
            report(error)
        } finally { scheduleNextFrame() }
    }

    private fun anchoredPosition(screen: Rectangle, deviceId: String, width: Int, height: Int): Pair<Point, IslandAnchor> {
        val savedAnchor = settings.positionAnchor
        val savedX = settings.positionX
        val savedY = settings.positionY
        val topLeft = dragTopLeft
        val position = when {
            topLeft != null -> {
                val bounds = Rectangle(topLeft.x, topLeft.y, width, height)
                val locked = dragAnchor ?: placementAnchor
                IslandPlacement.anchorPoint(bounds, locked) to locked
            }
            settings.screen == deviceId && savedAnchor != null && savedX != null && savedY != null ->
                Point(savedX, savedY) to savedAnchor
            else -> {
                val centerX = settings.legacyCenterX?.takeIf { settings.screen == deviceId }
                    ?: (screen.x + screen.width / 2)
                val top = settings.legacyTop?.takeIf { settings.screen == deviceId } ?: screen.y
                val legacyBounds = Rectangle(centerX - width / 2, top, width, height)
                val automatic = IslandPlacement.automaticAnchor(screen, legacyBounds)
                IslandPlacement.anchorPoint(legacyBounds, automatic) to automatic
            }
        }
        return if (settings.notch) IslandPlacement.attachToTop(screen, position.first, position.second) else position
    }

    private fun mainOnScreen() = Rectangle(panel.mainBounds).apply { translate(window.x + panel.x, window.y + panel.y) }

    private fun Rectangle.centerPoint() = Point(x + width / 2, y + height / 2)

    override fun close() {
        if (closed) return
        closed = true
        spectrumCapture.stop()
        fun release(name: String, action: () -> Unit) {
            try { action() } catch (error: Throwable) { IslandLog.failure("window", "release.$name.failed", error) }
        }
        release("scheduler") { frameScheduler.close() }
        release("systemUi") { systemUi?.close() }
        release("diagnostics") { diagnostics.close() }
        release("renderer") { renderer.close() }
        release("spout") { spout?.close() }
        release("panel") { panel.close() }
        release("menu") { menu.close() }
        release("pointerPresence") { pointerPresence?.close() }
        release("globalPointer") { globalPointer?.close() }
        release("inputRegion") { inputRegion?.close() }
        release("frame") { window.releaseFrame() }
        release("peer") { window.dispose() }
    }
}
