package io.github.solitaire.spwlyricsisland

import dev.gaboron.spw.api.ExternalPlayback
import io.github.solitaire.spwlyrics.integration.ExternalPlaybackClient as LyricsClient
import io.github.solitaire.spwisland.host.ExternalPlaybackClient as IslandClient
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwisland.core.IslandSettings
import io.github.solitaire.spwisland.host.HostPlaybackQueue
import io.github.solitaire.spwisland.host.parseExternalQueue
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.*

class ExternalPlaybackIntegrationTest {
    @Test fun optionalControlAndSnapshotsRespectTrackIdentityAndBounds() {
        val queue = arrayOf(arrayOf("42", "Next", "Artist"))
        val bins = FloatArray(16) { .25f }
        var broken = false
        val extras = object : ExternalPlayback.Extras {
            override fun queueAvailable() = if (broken) error("unavailable") else true
            override fun spectrumAvailable() = true
            override fun queue(current: ExternalPlayback.Identity) = queue
            override fun spectrum(current: ExternalPlayback.Identity) = arrayOf<Any>(48000, bins)
        }
        val commands = mutableListOf<Pair<String, Long>>()
        ExternalPlayback("test.extra." + UUID.randomUUID(), { _, command, value ->
            commands.add(command to value)
        }, extras).use { source ->
            val island = IslandClient()
            source.publish(track("A"), true, true, 0, 70, 1.0, emptyMap(), "repeatOne")
            val first = assertNotNull(island.snapshot())
            assertEquals("REPEAT_ONE", first.playbackMode?.name)
            assertTrue(first.queueAvailable)
            val islandEntry = assertNotNull(island.queue(first)).entries.single()
            assertEquals("external:42", islandEntry.id)
            assertEquals("Next", islandEntry.title)
            assertFalse(island.control(first, "mode", 4))
            assertTrue(island.control(first, "mode", 3))
            assertFalse(island.control(first, "queue", 0))
            assertTrue(island.control(first, "queue", 42))
            assertEquals(listOf("mode" to 3L, "queue" to 42L), commands)
            fun read(operation: String) = java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(
                first.sourceName, operation, arrayOf<Any>(first.sessionId, first.trackRevision, first.uri),
                arrayOf("java.lang.String", "long", "java.lang.String"))
            val savedQueue = read("queue") as Array<*>
            val savedSpectrum = read("spectrum") as Array<*>
            bins[0] = Float.NaN
            queue[0][0] = "9999999999999999999"
            assertEquals("42", (savedQueue.single() as Array<*>)[0])
            assertNull(island.queue(first))
            assertEquals(.25f, (savedSpectrum[1] as FloatArray)[0])
            assertNull(read("queue"))
            assertNull(read("spectrum"))
            broken = true
            assertEquals(first.identity, island.snapshot()?.identity)
            broken = false
            bins[0] = .25f
            queue[0][0] = "42"
            source.publish(track("B"), true, false, 0, 70, 1.0)
            assertNull(read("queue"))
            assertNull(read("spectrum"))
            val latest = assertNotNull(island.snapshot())
            assertNull(latest.playbackMode)
            assertFalse(island.control(latest, "mode", 1))
            assertNull(island.queue(first))
            assertFalse(island.control(first, "queue", 42))
        }
    }

    @Test fun directProviderQueueRejectsMalformedRowsAndDuplicateOrUnboundedIds() {
        val valid = arrayOf("1", "Title", "Artist")
        val max = Array(500) { arrayOf((it + 1).toString(), "t", "a") }
        assertEquals(500, assertNotNull(parseExternalQueue(max)).entries.size)
        assertNull(parseExternalQueue(max + arrayOf(arrayOf("501", "t", "a"))))
        assertNull(parseExternalQueue(arrayOf(valid, arrayOf("01", "duplicate", ""))))
        for (value in listOf("", "0", "-1", "+2", " 2", "９", "9223372036854775808"))
            assertNull(parseExternalQueue(arrayOf(arrayOf(value, "t", "a"))))
        assertNull(parseExternalQueue(arrayOf(arrayOf("1", "only two"))))
        assertNull(parseExternalQueue(arrayOf(arrayOf("1", "t", null))))
        assertNull(parseExternalQueue(arrayOf(arrayOf<Any>(1, "t", "a"))))
        assertNull(parseExternalQueue(arrayOf(arrayOf("1", "x".repeat(4097), "a"))))
        assertNull(parseExternalQueue(arrayOf<Any?>(null)))
        assertTrue(assertNotNull(parseExternalQueue(emptyArray<Any>())).entries.isEmpty())
    }

    @Test fun queueSelectionFollowsDisplayedSessionAndRejectsReusedTokens() {
        val rows = AtomicReference(arrayOf(arrayOf("7", "First", "Artist")))
        val commands = LinkedBlockingQueue<String>()
        val errors = LinkedBlockingQueue<Throwable>()
        val options = AtomicReference(IslandSettings())
        val extras = object : ExternalPlayback.Extras {
            override fun queueAvailable() = true
            override fun queue(current: ExternalPlayback.Identity) = rows.get()
        }
        ExternalPlayback("test.queue." + UUID.randomUUID(), { _, command, token ->
            commands.add("$command/$token")
        }, extras).use { source ->
            source.publish(track("A"), true, true, 0, 80, 1.0)
            val client = IslandClient()
            val displayed = AtomicReference(assertNotNull(client.snapshot()))
            val sampled = LinkedBlockingQueue<Unit>()
            HostPlaybackQueue(options::get, client, displayed::get, { sampled.add(Unit) }, { errors.add(it) }).use { queue ->
                fun awaitState(test: () -> Boolean) {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                    while (!test() && System.nanoTime() < deadline) Thread.sleep(5)
                    assertTrue(test(), "Queue state did not settle, errors = $errors")
                }
                fun entry() = queue.snapshot?.entries?.singleOrNull()
                queue.show(true)
                assertNotNull(sampled.poll(3, TimeUnit.SECONDS))
                assertNull(queue.snapshot) // Disabled by default.
                options.set(IslandSettings(controlPlaybackQueue = true))
                queue.refresh()
                awaitState { entry()?.title == "First" }
                val first = assertNotNull(entry()).id
                rows.set(arrayOf(arrayOf("7", "Replaced", "Artist")))
                queue.play(first)
                awaitState { entry()?.title == "Replaced" }
                val replacement = assertNotNull(entry()).id
                assertNotEquals(first, replacement)
                queue.play(first)
                source.publish(track("B"), true, true, 0, 80, 1.0)
                queue.play(replacement)
                queue.refresh()
                awaitState { queue.snapshot == null } // The display still refers to A.
                displayed.set(assertNotNull(client.snapshot()))
                queue.refresh()
                awaitState { entry() != null }
                val next = assertNotNull(entry()).id
                assertNotEquals(replacement, next)
                queue.play(replacement)
                queue.play(next)
                assertEquals("queue/7", commands.poll(3, TimeUnit.SECONDS))
                queue.show(false)
                queue.play(next)
                awaitState { queue.snapshot == null }
                queue.show(true)
                awaitState { entry() != null }
                options.set(IslandSettings())
                queue.play(assertNotNull(entry()).id)
                queue.refresh()
                awaitState { queue.snapshot == null }
                assertTrue(commands.isEmpty(), "An obsolete selection was accepted")
                assertTrue(errors.isEmpty(), errors.toString())
            }
        }
    }

    @Test fun optionalRecordingIdsAreValidatedAndClearedByLegacyPublish() {
        ExternalPlayback("test.ids." + UUID.randomUUID()).use { source ->
            val client = LyricsClient()
            val ids = mapOf("serviceId" to "Ab=C")
            source.publish(track("A"), true, false, 0, 80, 1.0, ids, "shuffle")
            assertEquals(ids, assertNotNull(client.snapshot()).recordingIds)
            assertFailsWith<IllegalArgumentException> {
                source.publish(track("A"), true, false, 0, 80, 1.0, ids + ("SERVICEID" to "b"), "")
            }
            assertEquals(ids, assertNotNull(client.snapshot()).recordingIds)
            source.publish(track("A"), true, false, 0, 80, 1.0)
            assertTrue(assertNotNull(client.snapshot()).recordingIds.isEmpty())
        }
    }

    @Test fun sharesLyricsAndRejectsOldIdentityAcrossAToBToA() {
        ExternalPlayback("test." + UUID.randomUUID()).use { source ->
            val lyrics = LyricsClient()
            val island = IslandClient()
            source.publish(track("A"), true, false, 1_000, 80, 1.0)
            source.setSourceLyrics(ExternalPlayback.Lyrics.lrc("[00:01.00]original", 100))
            val first = assertNotNull(lyrics.snapshot())
            assertEquals(first.identity, island.snapshot()?.identity)
            assertEquals("[00:01.00]original", lyrics.sourceLyrics(first)?.content)
            assertTrue(lyrics.submit(first, "lrc", "[00:01.00]selected", "[00:01.00]selected", 250))
            assertEquals("[00:01.00]selected", island.lyrics(assertNotNull(island.snapshot()))?.spl)
            assertTrue(lyrics.clear(first))
            assertEquals("[00:01.00]original", island.lyrics(assertNotNull(island.snapshot()))?.spl)
            source.publish(track("B"), true, false, 0, 80, 1.0)
            source.publish(track("A"), true, false, 0, 80, 1.0)
            val latest = assertNotNull(lyrics.snapshot())
            assertNotEquals(first.identity, latest.identity)
            assertFalse(lyrics.submit(first, "lrc", "stale", "stale", 0))
            assertFalse(island.control(assertNotNull(island.snapshot()).copy(trackRevision = first.trackRevision), "play"))
            assertNull(lyrics.sourceLyrics(latest))
        }
    }

    @Test fun sourceHandoffAndLeaseExpirationRestoreDiscovery() {
        ExternalPlayback("test.first." + UUID.randomUUID()).use { first ->
            first.publish(track("A"), true, false, 0, 100, 1.0)
            val client = LyricsClient()
            val firstTrack = assertNotNull(client.snapshot())
            ExternalPlayback("test.second." + UUID.randomUUID()).use { second ->
                second.publish(track("B"), true, false, 0, 100, 1.0)
                assertEquals("B", client.snapshot()?.title)
                second.publish(track("B"), false, false, 0, 100, 1.0)
                assertEquals(firstTrack.identity, client.snapshot()?.identity)
            }
            val field = ExternalPlayback::class.java.getDeclaredField("updatedAtNanos")
            field.isAccessible = true
            field.setLong(first, System.nanoTime() - ExternalPlayback.LEASE_NANOS - 1_000_000L)
            assertNull(client.snapshot())
            assertNull(IslandClient().snapshot())
            first.touch()
            assertNotEquals(firstTrack.identity, assertNotNull(client.snapshot()).identity)
            assertFalse(client.clear(firstTrack))
        }
    }

    @Test fun routesControlsToSelectedProviderAndRetainsPausedPosition() {
        val commands = mutableListOf<Pair<String, Long>>()
        ExternalPlayback("test.control." + UUID.randomUUID()) { _, command, value ->
            commands += command to value
            true
        }.use { source ->
            source.publish(track("A"), true, false, 1_234, 70, 2.0)
            val client = IslandClient()
            val current = assertNotNull(client.snapshot())
            assertEquals(1_234, current.currentPosition())
            assertTrue(client.seek(current, 2_000))
            assertTrue(client.volume(current, 95))
            assertEquals(listOf("seek" to 2_000L, "volume" to 95L), commands)
        }
    }

    @Test fun externalCacheIdentityIsStableAcrossMetadataAndIsolatedByProvider() {
        val local = TrackQuery("Song", listOf("Artist"), "Album", path = "D:/music/song.flac")
        val external = local.copy(path = "", playbackProvider = "one", playbackUri = "urn:test:1")
        assertNotEquals(local.key, external.key)
        assertEquals(external.key, external.copy(title = "Renamed", playbackTrackRevision = 4).key)
        assertNotEquals(external.key, external.copy(playbackProvider = "two").key)
    }

    private fun track(id: String) = ExternalPlayback.Track("urn:test:$id", id, "artist", "album", "", 180_000)
}
