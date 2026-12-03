package io.github.solitaire.spwisland.platform

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackdropWakeTest {
    @Test fun coalescesUntilSamplingAndFallsBackWhenDispatcherStops() {
        val job = Job()
        val frames = Channel<Unit>(Channel.CONFLATED)
        val wake = WindowsGpuTextureImport.BackdropWake(job, frames)

        assertTrue(wake.request())
        assertTrue(frames.tryReceive().isSuccess)
        assertTrue(wake.request())
        assertTrue(frames.tryReceive().isFailure)
        wake.sampleStarted()
        assertTrue(wake.request())
        assertTrue(frames.tryReceive().isSuccess)
        job.cancel()
        assertFalse(wake.request())
        frames.close()
    }

    @Test fun closedChannelSelectsEdtFallback() {
        val job = Job()
        val frames = Channel<Unit>(Channel.CONFLATED)
        frames.close()
        val wake = WindowsGpuTextureImport.BackdropWake(job, frames)
        assertFalse(wake.request())
        assertFalse(wake.request())
        job.cancel()
    }
}
