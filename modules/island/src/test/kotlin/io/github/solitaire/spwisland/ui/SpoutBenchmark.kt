// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.*
import java.lang.management.ManagementFactory
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

/** Opt-in Windows benchmark. A synthetic hidden island with real frame scheduling and Spout uploads. */
object SpoutBenchmark {
    @JvmStatic fun main(args: Array<String>) {
        val (width, height) = args[0].split('x').map { it.toInt() }
        val hz = args[1].toInt()
        val seconds = args[2].toLong()
        require(width in 320..3840 && height in 128..2160 && hz in 1..120 && seconds > 10)
        val displayInterval = 1_000_000_000L / hz
        val sender = "SPW Benchmark " + ProcessHandle.current().pid()
        val settings = IslandSettings(enabled = false, experimentalMultiLine = true,
            backgroundStyle = IslandBackgroundStyle.CLASSIC, backgroundMaterial = BackgroundMaterial.FLOWING_LIGHT,
            backgroundProgress = BackgroundProgressMode.FILL, outlineStyle = LyricOutlineStyle.DISSOLVE,
            spout = SpoutSettings(true, sender, 60, width, height, 0))
        val track = Track("OBS pipeline test", "Synthetic fixture", "")
        val metadata = TrackMetadata(240_000, 0x1B97C3, null)
        val text = "OBS   0123456789   0123456789"
        val lines = List(60) { index ->
            val start = index * 4_000L
            LyricLine(start, start + 4_000, text, "透 明 画 布    /    渲 染 测 试",
                text.mapIndexed { i, c ->
                    Word(start + 4_000 * i / text.length, start + 4_000 * (i + 1) / text.length, c.toString())
                })
        }
        val levels = FloatArray(32) { (it % 5) / 6f }
        val bean = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        val wakes = AtomicInteger()
        val error = AtomicReference<Throwable>()
        val stop = CountDownLatch(1)
        val failed: (Throwable) -> Unit = { error.compareAndSet(null, it); stop.countDown() }
        val clock = IslandFrameClock()
        val output = SpoutOutput(failed)
        lateinit var scheduler: IslandFrameScheduler
        val start = System.nanoTime()
        SwingUtilities.invokeAndWait {
            scheduler = IslandFrameScheduler(failed) {
                try {
                    val now = System.nanoTime()
                    wakes.incrementAndGet()
                    clock.frameStarted(now)
                    val retry = clock.earlyDeliveryDelay(now, displayInterval)
                    if (retry == null) {
                        val ms = ((now - start) / 1_000_000 + 116_000) % metadata.durationMs
                        val snapshot = PlaybackSnapshot(track, lines[(ms / 4_000).toInt()], ms, true,
                            PlaybackStatus.READY, metadata)
                        output.tick(settings, snapshot, levels, now)
                    }
                    val desktop = retry ?: 200_000_000L
                    val interval = output.intervalFrom(now)?.let { clock.intervalWithSpout(desktop, it) } ?: desktop
                    val end = System.nanoTime()
                    val precise = output.needsPreciseTiming
                    clock.scheduled(end, interval, precise, scheduler.schedule(now, interval, precise, end))
                } catch (t: Throwable) { failed(t) }
            }
            scheduler.schedule(System.nanoTime(), 0L, false)
        }
        try {
            if (!stop.await(10, TimeUnit.SECONDS)) {
                val cpu = bean.processCpuTime
                val first = System.nanoTime()
                val initial = wakes.get()
                if (!stop.await(seconds - 10, TimeUnit.SECONDS)) {
                    val elapsed = (System.nanoTime() - first) / 1e9
                    val used = bean.processCpuTime
                    check(used >= cpu && cpu >= 0L)
                    System.out.printf(Locale.ROOT,
                        "BENCH canvas=%s hz=%d steadySeconds=%.3f cpuMsPerSecond=%.3f wakeupsPerSecond=%.3f%n",
                        args[0], hz, elapsed, (used - cpu) / 1e6 / elapsed, (wakes.get() - initial) / elapsed)
                }
            }
        } finally {
            SwingUtilities.invokeAndWait { scheduler.close(); output.close() }
        }
        error.get()?.let { throw it }
    }
}
