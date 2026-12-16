// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.platform

import org.junit.jupiter.api.Test
import java.util.Properties
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SkikoBindingTest {
    private val key = "skiko.library.path"

    @Test fun hostFinishesBeforePluginOverrideAndConcurrentCallsOnlyBindOnce() {
        val props = Properties().apply { setProperty(key, "application") }
        val binding = SkikoBinding()
        val host = AtomicInteger()
        val plugin = AtomicInteger()
        val gate = CyclicBarrier(6)
        Executors.newFixedThreadPool(6).use { pool ->
            val calls = List(6) {
                pool.submit {
                    gate.await(5, TimeUnit.SECONDS)
                    binding.load(props, {
                        assertEquals("application", props.getProperty(key))
                        host.incrementAndGet()
                    }, { "island" }) {
                        assertEquals(1, host.get())
                        assertEquals("island", props.getProperty(key))
                        plugin.incrementAndGet()
                    }
                }
            }
            calls.forEach { it.get(10, TimeUnit.SECONDS) }
        }
        assertEquals(1, plugin.get())
        assertEquals(1, host.get())
        assertEquals("application", props.getProperty(key))
    }

    @Test fun failingEitherLoaderKeepsOriginalPathAndPermitsRetry() {
        val props = Properties()
        val binding = SkikoBinding()
        assertFailsWith<UnsatisfiedLinkError> {
            binding.load(props, { throw UnsatisfiedLinkError("host") }, { error("early") }) { error("early") }
        }
        assertNull(props.getProperty(key))
        assertFailsWith<UnsatisfiedLinkError> {
            binding.load(props, {}, { "island" }) { throw UnsatisfiedLinkError("plugin") }
        }
        assertNull(props.getProperty(key))
        var completed = false
        binding.load(props, {}, { "island" }) { completed = true }
        assertEquals(true, completed)
        assertNull(props.getProperty(key))
    }

    @Test fun lateSettingChangeIsNotUndone() {
        val props = Properties().apply { setProperty(key, "application") }
        SkikoBinding().load(props, {}, { "island" }) { props.setProperty(key, "other") }
        assertEquals("other", props.getProperty(key))
    }
}
