// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.platform

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import io.github.solitaire.spwisland.core.SpoutSettings
import java.util.Base64

/** EDT only. An opt-in render heartbeat, never a test for the existence of an ordinary Spout receiver. */
internal class SpoutSceneDemand(private val report: (Throwable) -> Unit) : AutoCloseable {
    private var handle: WinNT.HANDLE? = null
    private var sender: String? = null
    private var checkedAt: Long? = null
    private var signalledAt: Long? = null
    private var reported = false

    fun active(output: SpoutSettings, now: Long): Boolean {
        if (!output.enabled || !output.sceneOnly) {
            if (sender != null) close()
            return output.enabled
        }
        if (output.name != sender) {
            close()
            sender = output.name
        }
        val last = checkedAt
        if (last == null || now - last >= if (handle == null) RETRY_NS else POLL_NS) {
            checkedAt = now
            try {
                val kernel = Kernel32.INSTANCE
                val event = handle ?: checkNotNull(kernel.CreateEvent(null, false, false, eventName(output.name))) {
                    "无法创建 OBS 按需输出事件，请检查 Windows 会话或关闭按需选项。"
                }.also { handle = it }
                when (kernel.WaitForSingleObject(event, 0)) {
                    0 -> signalledAt = now
                    258 -> Unit // WAIT_TIMEOUT, nonblocking
                    else -> error("无法读取 OBS 按需输出事件。")
                }
                reported = false
            } catch (failure: Exception) {
                handle?.let { Kernel32.INSTANCE.CloseHandle(it) }
                handle = null
                signalledAt = null
                if (!reported) { reported = true; report(failure) }
            }
        }
        return signalledAt?.let { now - it < TIMEOUT_NS } == true
    }

    override fun close() {
        handle?.let { Kernel32.INSTANCE.CloseHandle(it) }
        handle = null
        sender = null
        signalledAt = null
        checkedAt = null
        reported = false
    }

    companion object {
        private const val POLL_NS = 100_000_000L
        private const val RETRY_NS = 3_000_000_000L
        private const val TIMEOUT_NS = 1_800_000_000L
        internal fun eventName(sender: String): String = "Local\\SPWLI.Scene.1." +
            Base64.getUrlEncoder().withoutPadding().encodeToString(sender.toByteArray(Charsets.US_ASCII))
    }
}
