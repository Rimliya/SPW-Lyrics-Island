package io.github.solitaire.spwisland.platform

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackdropWakeTest {
    @Test fun coalescesUntilSamplingAndFallsBackWhenDispatcherStops() {
        val job = Job()
        val frames = Channel<Unit>(Channel.CONFLATED)
        val update = AtomicBoolean()
        val wake = WindowsGpuTextureImport.BackdropWake(job, frames, update)

        assertTrue(wake.request())
        assertTrue(update.getAndSet(false))
        assertTrue(frames.tryReceive().isSuccess)
        assertTrue(wake.request())
        assertTrue(frames.tryReceive().isFailure)
        wake.sampleStarted()
        assertTrue(wake.request())
        assertTrue(update.getAndSet(false))
        assertTrue(frames.tryReceive().isSuccess)
        job.cancel()
        assertFalse(wake.request())
        frames.close()
    }

    @Test fun closedChannelSelectsEdtFallback() {
        val job = Job()
        val frames = Channel<Unit>(Channel.CONFLATED)
        frames.close()
        val update = AtomicBoolean()
        val wake = WindowsGpuTextureImport.BackdropWake(job, frames, update)
        assertFalse(wake.request())
        assertFalse(wake.request())
        job.cancel()
    }
}
