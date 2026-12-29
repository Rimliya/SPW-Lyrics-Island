package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.TrackQuery
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class LyricsStartupRecoveryTest {
    private val query = TrackQuery("Fixture", listOf("Artist"), "", path = "D:/fixture.flac")

    private class Reloads : LyricsRefreshBridge {
        var count = 0
        override fun reloadCurrentLyrics(): Boolean {
            count++
            return true
        }
    }

    @Test fun slowReadAndIntentionalHostHandbackDoNotTriggerAnotherLoad() {
        val reloads = Reloads()
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        Executors.newSingleThreadScheduledExecutor().use { worker ->
            LyricsStartupRecovery(worker, { query }, reloads) { true }.use { recovery ->
                val read = worker.submit<String?> {
                    recovery.beforeLoad(query) {
                        entered.countDown()
                        check(resume.await(5, TimeUnit.SECONDS))
                        null
                    }
                }
                try {
                    assertTrue(entered.await(5, TimeUnit.SECONDS))
                    repeat(3) { recovery.recover() }
                    assertEquals(0, reloads.count)
                } finally {
                    resume.countDown()
                }
                assertNull(read.get(5, TimeUnit.SECONDS))
                recovery.recover()
                assertEquals(0, reloads.count)
                assertEquals("normal", recovery.beforeLoad(query) { "normal" })
            }
        }
    }

    @Test fun failedReadAllowsExactlyOneSuccessfulRecovery() {
        val reloads = Reloads()
        Executors.newSingleThreadScheduledExecutor().use { worker ->
            LyricsStartupRecovery(worker, { query }, reloads) { true }.use { recovery ->
                assertFailsWith<IllegalStateException> {
                    recovery.beforeLoad(query) { error("fixture unavailable") }
                }
                repeat(3) { recovery.recover() }
                assertEquals(1, reloads.count)
            }
        }
    }

    @Test fun callbackDuringDiscoveryAndNewerTrackBothSupersedePendingRecovery() {
        Executors.newSingleThreadScheduledExecutor().use { worker ->
            val reloads = Reloads()
            lateinit var recovery: LyricsStartupRecovery
            recovery = LyricsStartupRecovery(worker, { query }, reloads) {
                recovery.beforeLoad(query) { "delivered" }
                true
            }
            recovery.use { session ->
                repeat(2) { session.recover() }
                assertEquals(0, reloads.count)
            }
            val newer = query.copy(path = "D:/second.flac")
            LyricsStartupRecovery(worker, { newer }, reloads) { true }.use { next ->
                next.beforeLoad(query) {
                    next.beforeLoad(newer) { "new" }
                    "late"
                }
                next.recover()
                assertEquals(0, reloads.count)
            }
        }
    }
}
