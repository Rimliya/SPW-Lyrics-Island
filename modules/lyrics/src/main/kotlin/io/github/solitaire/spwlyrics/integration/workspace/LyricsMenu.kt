package io.github.solitaire.spwlyrics.integration.workspace

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.popup.PopupActionMenu
import io.github.solitaire.spwlyrics.integration.composeui.DesktopButton
import io.github.solitaire.spwlyrics.integration.composeui.DesktopGlyph

@Composable
@OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
internal fun <T> LyricsMenu(label: String, choices: List<T>, selected: T, title: (T) -> String,
    select: (T) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        DesktopButton(label, { expanded = true }, enabled = enabled, glyph = DesktopGlyph.Chevron)
        PopupActionMenu(expanded && enabled, { expanded = false }) {
            choices.forEach { choice ->
                radioItem(text = { Text(title(choice)) }, selected = choice == selected, onClick = { select(choice) })
            }
        }
    }
}
