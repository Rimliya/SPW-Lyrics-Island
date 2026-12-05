package io.github.solitaire.spwlyrics.integration.hostui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.moriafly.salt.ui.popup.PopupMenuScope
import io.github.solitaire.spwlyrics.integration.composeui.DesktopGlyph
import io.github.solitaire.spwlyrics.integration.composeui.DesktopIcon

@OptIn(UnstableSaltUiApi::class)
internal fun PopupMenuScope.lyricsToolItem(title: String, glyph: DesktopGlyph, open: () -> Unit) {
    item(
        text = { Text(title) },
        onClick = open,
        leadingIcon = { DesktopIcon(glyph, SaltTheme.colors.text, Modifier.size(16.dp)) },
    )
}
