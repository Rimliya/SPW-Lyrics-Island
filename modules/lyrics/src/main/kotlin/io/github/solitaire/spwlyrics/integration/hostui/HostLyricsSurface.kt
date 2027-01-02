@file:OptIn(androidx.compose.runtime.InternalComposeApi::class)
package io.github.solitaire.spwlyrics.integration.hostui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import io.github.solitaire.spwlyrics.integration.workspace.LocalReducedMotion
import io.github.solitaire.spwlyrics.integration.workspace.prefersReducedMotion
import androidx.compose.runtime.currentComposer
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.solitaire.spwlyrics.integration.workspace.LyricsWorkspace
import io.github.solitaire.spwlyrics.integration.workspace.LyricsTransition

/** Retain the host composition/state while hiding its page ink beneath the transparent workspace. */
@Composable
internal fun HostLyricsSurface(bridge: HostUiBridge, workspace: LyricsWorkspace) {
    val visibleSession = workspace.session
    val active = visibleSession != null
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().drawWithContent { if (!active) drawContent() }
            .focusProperties { canFocus = !active }
            .pointerInput(active) {
                if (active) awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
            .then(if (active) Modifier.clearAndSetSemantics {} else Modifier)) {
            bridge.HostPage()
            bridge.capture(currentComposer)
        }
        val reduced = remember(visibleSession) { prefersReducedMotion() }
        CompositionLocalProvider(LocalReducedMotion provides reduced) {
            LyricsTransition(visibleSession, Modifier.fillMaxSize(), initialValue = null) { session ->
                if (session != null) HostLyricsPage(workspace, session)
            }
        }
    }
}
