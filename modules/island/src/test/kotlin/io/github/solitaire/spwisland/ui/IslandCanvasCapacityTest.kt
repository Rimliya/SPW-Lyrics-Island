package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.*
import java.awt.Rectangle
import kotlin.test.*

class IslandCanvasCapacityTest {
    @Test fun queueDoesNotMoveOrResizeTheCanvasOnFirstOpenOrReopen() {
        val screens = listOf(Rectangle(0, 0, 1920, 1080), Rectangle(-400, -50, 400, 380))
        val phases = listOf(0.0 to 0.0, .5 to 0.0, 1.0 to 0.0, 1.0 to .01, 1.0 to .5,
            1.0 to 1.0, 1.0 to .35, 1.0 to 0.0, 0.0 to 0.0, 1.0 to 1.0)
        for (screen in screens) for (shape in IslandShape.entries) {
            for (horizontal in HorizontalAnchor.entries) for (vertical in VerticalAnchor.entries) {
                if (shape == IslandShape.NOTCH && vertical != VerticalAnchor.TOP) continue
                val anchor = IslandAnchor(horizontal, vertical)
                for (maxWidth in listOf(280, 360, 640, 1200)) {
                    val settings = IslandSettings(controlPlaybackQueue = true, shape = shape, maxWidth = maxWidth)
                    val pivot = IslandPlacement.anchorPoint(screen, anchor)
                    val main = IslandPlacement.bounds(screen, pivot, minOf(maxWidth, 285), 58, anchor)
                    val capacity = IslandCanvasCapacity()
                    var current = Rectangle()
                    var initial: Rectangle? = null
                    for ((index, phase) in phases.withIndex()) {
                        val (expansion, reveal) = phase
                        val controls = ControlIsland.place(screen, main, vertical, maxWidth, expansion, reveal)
                        val island = controls?.panelBounds(main) ?: main
                        val next = capacity.place(screen, main, island, anchor, settings, 58, 58, current,
                            now = index * 3_000_000_000L, settled = reveal == 0.0 || reveal == 1.0)
                        if (initial == null) initial = next
                        assertEquals(initial, next, "screen=$screen shape=$shape anchor=$anchor maxWidth=$maxWidth phase=$phase")
                        assertTrue(screen.contains(next) && next.contains(island))
                        current = next
                    }
                }
            }
        }
    }

    @Test fun queueSpaceIsOptionalAndReleasedAfterSettling() {
        val screen = Rectangle(0, 0, 1920, 1080)
        val main = Rectangle(280, 0, 280, 58)
        val off = IslandSettings(maxWidth = 360)
        val on = off.copy(controlPlaybackQueue = true)
        val capacity = IslandCanvasCapacity(100)
        var current = Rectangle()
        fun step(settings: IslandSettings, now: Long, settled: Boolean = true) {
            current = capacity.place(screen, main, main, IslandAnchor(HorizontalAnchor.LEFT, VerticalAnchor.TOP),
                settings, 58, 58, current, now, settled)
        }
        step(off, 0)
        val original = current.size
        assertEquals(394, original.width)
        assertEquals(256, original.height)
        step(on, 1)
        val reserved = current.size
        assertTrue(reserved.width >= ControlIsland.QUEUE_WIDTH)
        assertTrue(reserved.height >= main.height + ControlIsland.QUEUE_EXTENT)
        step(on, 201)
        step(on, 401)
        assertEquals(reserved, current.size)
        step(off, 402, settled = false)
        step(off, 502)
        step(off, 601)
        assertEquals(reserved, current.size)
        step(off, 602)
        assertEquals(original, current.size)
    }

    @Test fun queueReservationFollowsWorkAreaAnchorWidthAndLyricChanges() {
        val screen = Rectangle(0, 0, 1920, 1080)
        val main = Rectangle(280, 420, 281, 100)
        val capacity = IslandCanvasCapacity()
        fun checkLayout(vertical: VerticalAnchor, maxWidth: Int) {
            val anchor = IslandAnchor(HorizontalAnchor.LEFT, vertical)
            val settings = IslandSettings(maxWidth = maxWidth, controlPlaybackQueue = true)
            val initial = capacity.place(screen, main, main, anchor, settings, main.height, main.height,
                Rectangle(), now = 0, settled = false)
            val open = checkNotNull(ControlIsland.place(screen, main, vertical, maxWidth, 1.0, 1.0)).panelBounds(main)
            assertTrue(initial.contains(open), "Expected $open in $initial on $screen")
            assertEquals(initial, capacity.place(screen, main, open, anchor, settings, main.height, main.height,
                initial, now = 1, settled = false))
        }
        checkLayout(VerticalAnchor.TOP, 640)
        checkLayout(VerticalAnchor.BOTTOM, 640)
        checkLayout(VerticalAnchor.BOTTOM, 280)
        main.setLocation(1450, 420)
        checkLayout(VerticalAnchor.BOTTOM, 280)
        screen.setBounds(1380, 370, 920, 720)
        checkLayout(VerticalAnchor.BOTTOM, 280)
    }

    @Test fun preparedLyricsAndOpaqueWindowsKeepSeparateBounds() {
        val screen = Rectangle(0, 0, 1920, 1080)
        val main = Rectangle(820, 0, 280, 58)
        val settings = IslandSettings(maxWidth = 360, controlPlaybackQueue = true)
        val capacity = IslandCanvasCapacity()
        val visible = capacity.place(screen, main, main, IslandAnchor.TOP_CENTER, settings,
            desiredHeight = 100, reservedLyricsHeight = 200, current = null, now = 0, settled = true)
        assertTrue(capacity.height >= 200 + ControlIsland.QUEUE_EXTENT)
        assertEquals(Rectangle(806, 0, 308, 60), visible)
        val tall = capacity.place(screen, main, main, IslandAnchor.TOP_CENTER, settings,
            desiredHeight = 300, reservedLyricsHeight = 100, current = Rectangle(), now = 1, settled = false)
        assertTrue(tall.height >= 300 + ControlIsland.QUEUE_EXTENT)
    }

    @Test fun growsImmediatelyAndWaitsForSettledShrink() {
        val capacity = IslandCanvasCapacity(100)
        capacity.update(1_000, 600, 0, false)
        capacity.update(600, 200, 1_000, false)
        assertEquals(600, capacity.height)
        capacity.update(600, 200, 1_100, true)
        capacity.update(600, 200, 1_199, true)
        assertEquals(600, capacity.height)
        capacity.update(600, 200, 1_200, true)
        assertEquals(600, capacity.width)
        assertEquals(200, capacity.height)
    }

    @Test fun animationAndGrowthCancelPendingShrink() {
        val capacity = IslandCanvasCapacity(100)
        capacity.update(1_000, 600, 0, true)
        capacity.update(600, 200, 10, true)
        capacity.update(600, 200, 110, false)
        capacity.update(600, 200, 200, true)
        assertEquals(600, capacity.height)
        capacity.update(1_200, 600, 250, true)
        assertEquals(1_200, capacity.width)
        capacity.update(600, 200, 300, true)
        capacity.update(600, 200, 399, true)
        assertEquals(600, capacity.height)
        capacity.update(600, 200, 400, true)
        assertEquals(200, capacity.height)
    }

    @Test fun smallFluctuationsKeepCapacityAndResetReleasesIt() {
        val capacity = IslandCanvasCapacity(100)
        capacity.update(1_000, 600, 0, true)
        capacity.update(980, 580, 10_000, true)
        capacity.update(980, 580, 20_000, true)
        assertEquals(1_000, capacity.width)
        assertEquals(600, capacity.height)
        capacity.reset()
        capacity.update(300, 100, 20_001, true)
        assertEquals(300, capacity.width)
        assertEquals(100, capacity.height)
    }
}
