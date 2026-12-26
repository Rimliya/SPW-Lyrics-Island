// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import com.sun.jna.platform.win32.Kernel32
import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.platform.SpoutSceneDemand
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import kotlin.test.*

class SpoutSceneTest {
    private val base = IslandSettings()
    private val still = PlaybackSnapshot(Track("Test", "Artist", ""), null, 1200L, false, PlaybackStatus.READY)

    @Test fun spoutCannotScheduleASecondWakeBeforeTheDesktopCanDeliver() {
        val clock = IslandFrameClock()
        val frame = 16_666_666L
        val hidden = 200_000_000L
        assertNull(clock.earlyDeliveryDelay(0L, frame))
        assertEquals(frame, clock.intervalWithSpout(hidden, frame - 230_000L))
        assertEquals(frame, clock.intervalWithSpout(frame, 2 * frame))
        assertEquals(2 * frame, clock.intervalWithSpout(hidden, 2 * frame))
        clock.scheduled(1_000_000L, frame, true, frame - 1_000_000L)
        val retry = assertNotNull(clock.earlyDeliveryDelay(frame - 400_000L, frame))
        assertEquals(400_000L, clock.intervalWithSpout(retry, 100_000L))
        assertNull(clock.earlyDeliveryDelay(frame, frame))
        // A change to 120 Hz must immediately allow the shorter interval.
        assertNull(clock.earlyDeliveryDelay(frame + frame / 2, frame / 2))
        assertEquals(frame / 2, clock.intervalWithSpout(hidden, frame / 2 - 1))
        assertEquals(frame, clock.intervalWithSpout(hidden, frame))
    }

    @Test fun nativeDeadlineKeepsSubMillisecondPrecisionAndRespectsDesktopCap() {
        assertEquals(16_666_666L, nextSpoutInterval(100_000_000L, 116_666_666L, false))
        assertEquals(133_333L, nextSpoutInterval(16_533_333L, 16_666_666L, false))
        assertNull(nextSpoutInterval(50_000_000L, 50_000_000L, false))
        assertNull(nextSpoutInterval(51_000_000L, 50_000_000L, false))
        assertEquals(80_000_000L, nextSpoutInterval(0, 1_000_000_000L, true))
        assertEquals(20_000_000L, nextSpoutInterval(980_000_000L, 1_000_000_000L, true))
    }

    @Test fun normalReceiversDoNotNeedTheScript() {
        assertFalse(base.spout.sceneOnly)
        SpoutSceneDemand { throw it }.use { gate ->
            assertTrue(gate.active(base.spout, 0))
            assertTrue(gate.active(base.spout, 50_000_000_000))
            assertFalse(gate.active(base.spout.copy(enabled = false), 55_000_000_000))
            assertTrue(gate.active(base.spout, 60_000_000_000))
        }
    }

    @Test fun eventIsLocalAndCannotEscapeItsNamespace() {
        assertEquals("Local\\SPWLI.Scene.1.U1BXIEx5cmljcyBJc2xhbmQ", SpoutSceneDemand.eventName("SPW Lyrics Island"))
        assertTrue(SpoutSceneDemand.eventName("\\%/".repeat(42) + "XY")
            .matches(Regex("""Local\\SPWLI\.Scene\.1\.[a-zA-Z0-9_-]{171}""")))
    }

    @Test @EnabledOnOs(OS.WINDOWS) fun renderHeartbeatExpiresAndCanReconnect() {
        val named = base.spout.copy(sceneOnly = true, name = "Scene Test ! / " + System.nanoTime())
        val kernel = Kernel32.INSTANCE
        SpoutSceneDemand { throw it }.use { gate ->
            assertFalse(gate.active(named, 0))
            val signal = checkNotNull(kernel.CreateEvent(null, false, false, SpoutSceneDemand.eventName(named.name)))
            try {
                assertTrue(kernel.SetEvent(signal))
                assertTrue(gate.active(named, 200_000_000L))
                assertTrue(gate.active(named, 200_000_000L))
                assertTrue(gate.active(named, 1_990_000_000L))
                assertFalse(gate.active(named, 2_000_000_000L))
                assertTrue(kernel.SetEvent(signal))
                assertTrue(gate.active(named, 2_300_000_000L))
                assertFalse(gate.active(named.copy(name = named.name + " alt"), 2_400_000_000L))
                assertTrue(gate.active(named.copy(sceneOnly = false), 2_500_000_000L))
                assertFalse(gate.active(named.copy(enabled = false), 2_600_000_000L))
                assertFalse(gate.active(named, 2_700_000_000L))
            } finally { assertTrue(kernel.CloseHandle(signal)) }
        }
    }

    @Test fun changedSnapshotOrSettingsImmediatelyWakeAQuietSender() {
        val c = SpoutIdleCadence()
        assertFalse(c.settled(base, still, 0))
        assertFalse(c.settled(base, still, 1_499_999_999))
        assertTrue(c.settled(base, still, 1_500_000_000))
        val seek = still.copy(positionMs = 2_000L)
        assertFalse(c.settled(base, seek, 1_600_000_000))
        assertTrue(c.settled(base, seek, 3_100_000_000))
        val font = base.copy(fontSize = 30)
        assertFalse(c.settled(font, seek, 3_200_000_000))
        assertTrue(c.settled(font, seek, 5_000_000_000))
        assertFalse(c.settled(font, seek.copy(playing = true), 5_000_000_001))
        assertFalse(c.settled(font, seek, 8_000_000_000))
        assertTrue(c.settled(font, seek, 10_000_000_000))
        c.reset()
        assertFalse(c.settled(font, seek, 11_000_000_000))
    }

    @Test fun liveMaterialsAreNeverThrottledAsStillFrames() {
        val c = SpoutIdleCadence()
        for (s in listOf(
            base.copy(backgroundMaterial = BackgroundMaterial.FLOWING_LIGHT),
            base.copy(backgroundStyle = IslandBackgroundStyle.ARTWORK_FLOW),
            base.copy(trailingContent = TrailingContent.CLOCK),
            base.copy(spectrumColorMode = SpectrumColorMode.COVER_FLOW)
        )) {
            assertFalse(c.settled(s, still, 0))
            assertFalse(c.settled(s, still, 10_000_000_000))
        }
        for (snap in listOf(still.copy(playing = true), still.copy(status = PlaybackStatus.BUFFERING))) {
            assertFalse(c.settled(base, snap, 0))
            assertFalse(c.settled(base, snap, 10_000_000_000))
        }
    }

    @Test fun hiddenDesktopReleasesSpectrumWhenFilterIsAbsent() {
        val changes = mutableListOf<Boolean>()
        val capture = WindowSpectrumCapture { changes += it }
        val hidden = base.copy(enabled = false, spout = base.spout.copy(sceneOnly = true))
        val pose = IslandHoverMotion.Pose.HIDDEN
        capture.update(hidden, true, pose, 0, false)
        assertTrue(changes.isEmpty())
        capture.update(hidden, true, pose, 500_000_000, true)
        capture.update(hidden, true, pose, 900_000_000, false)
        capture.update(hidden.copy(enabled = true), true, IslandHoverMotion.Pose.SHOWN, 1_500_000_000, false)
        capture.stop()
        assertEquals(listOf(true, false, true, false), changes)
    }
}
