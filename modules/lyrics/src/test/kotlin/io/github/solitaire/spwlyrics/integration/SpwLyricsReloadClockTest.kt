package io.github.solitaire.spwlyrics.integration

import kotlin.test.Test
import kotlin.test.assertEquals

class SpwLyricsReloadClockTest {
    private fun clockActions(initiallyPlaying: Boolean, resumeDuringPause: Boolean = false): List<String> {
        var playing = initiallyPlaying
        return buildList {
            preservePausedLyricsClock(
                isPlaying = { playing },
                pause = {
                    add("pause")
                    playing = resumeDuringPause
                },
                resume = { add("resume") },
            )
        }
    }

    @Test fun playingClockContinues() = assertEquals(emptyList(), clockActions(true))
    @Test fun pausedClockStopsAfterReload() = assertEquals(listOf("pause"), clockActions(false))
    @Test fun concurrentResumeRestartsClock() = assertEquals(listOf("pause", "resume"), clockActions(false, true))
}
