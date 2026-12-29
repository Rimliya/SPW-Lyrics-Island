package io.github.solitaire.spwlyrics.integration

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class HostLyricsClockTest {
    class Current {
        companion object {
            @JvmStatic fun `lyricsClock$lambda$0`(service: Current) = service.time
            @JvmStatic fun `lyricsClock$lambda$1`(service: Current) = 1f
            @JvmStatic fun `lyricsClock$lambda$2`(other: Any) = 12L
            @JvmStatic fun `lyricsEmitter$lambda$0`(service: Current) = -1L
        }
        val time = 1_234L
    }

    class Legacy {
        companion object {
            @JvmStatic fun `lyricsEmitter$lambda$1`(service: Legacy) = 789L
        }
    }

    class Ambiguous {
        companion object {
            @JvmStatic fun `lyricsClock$lambda$0`(service: Ambiguous) = 1L
            @JvmStatic fun `lyricsClock$lambda$1`(service: Ambiguous) = 2L
        }
    }

    @Test fun prefersClockAndChecksTheFullSignature() {
        assertEquals(1_234L, lyricsPositionMethod(Current::class.java).invoke(null, Current()))
    }

    @Test fun supportsEmitterOnEarlierPlayers() {
        assertFalse(SpwLyricsReloadClock.hasManagedLyricsClock(Legacy::class.java))
        assertEquals(789L, lyricsPositionMethod(Legacy::class.java).invoke(null, Legacy()))
    }

    @Test fun rejectsAmbiguousOrMissingClock() {
        assertFailsWith<IllegalArgumentException> { lyricsPositionMethod(Ambiguous::class.java) }
        assertFailsWith<NoSuchElementException> { lyricsPositionMethod(Any::class.java) }
    }
}
