package io.github.solitaire.spwlyrics.integration.metadataui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import org.junit.jupiter.api.Test

class LyricsHighlightingTest {
    @Test fun preservesTextSelectionAndIncompleteDrafts() {
        for (color in listOf(Color.White, Color.Black)) {
            val highlighting = LyricsHighlighting(color)
            for (draft in listOf(
                "\uFEFF<tt><p begin=\"1s\" end=\"2s\">测试<!-- pending",
                "[offset:+10]\n[00:01.20]<00:01.21>A",
                "<span begin=\"2s\"",
                "<tt><body>" + "<p begin=\"1s\">A</p>".repeat(1500),
            )) {
                val result = highlighting.filter(AnnotatedString(draft))
                check(result.text.text == draft && result.text.spanStyles.isNotEmpty())
                check(result.text.spanStyles.all { it.start >= 0 && it.start < it.end && it.end <= draft.length })
                for (index in listOf(0, draft.length / 2, draft.length)) {
                    check(result.offsetMapping.transformedToOriginal(index) == index)
                    check(result.offsetMapping.originalToTransformed(index) == index)
                }
            }
        }
    }
}
