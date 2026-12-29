package io.github.solitaire.spwlyrics.integration.batchui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.*
import io.github.solitaire.spwlyrics.application.LyricsBatchItemState
import io.github.solitaire.spwlyrics.application.LyricsBatchState
import io.github.solitaire.spwlyrics.integration.composeui.*
import io.github.solitaire.spwlyrics.integration.workspace.LyricsSection
import io.github.solitaire.spwlyrics.integration.workspace.LyricsListDivider

@OptIn(UnstableSaltUiApi::class)
@Composable
internal fun BatchTrackList(state: BatchProcessingState, filter: BatchTrackFilter, select: (String) -> Unit, modifier: Modifier) {
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val scrollbar = remember { MutableInteractionSource() }
    val target = if (state.snapshot.state == LyricsBatchState.RUNNING) filter.following else -1
    val following = rememberBatchAutoFollow(target, list, scrollbar)
    var cursor by remember(state.keys) { mutableIntStateOf(-1) }
    LaunchedEffect(cursor) {
        if (cursor in 0 until filter.size && list.layoutInfo.visibleItemsInfo.none { it.index == cursor }) list.animateScrollToItem(cursor)
    }
    LyricsSection(modifier) {
        Box(Modifier.fillMaxSize().then(following.modifier).focusRequester(focus).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || filter.size == 0) false else {
              if (event.key in listOf(Key.DirectionDown, Key.DirectionUp, Key.PageDown, Key.PageUp, Key.MoveHome, Key.MoveEnd, Key.Spacebar)) following.userInput()
              when (event.key) {
                Key.DirectionDown -> { cursor = (cursor + 1).coerceAtMost(filter.size - 1); true }
                Key.DirectionUp -> { cursor = (cursor - 1).coerceIn(0, filter.size - 1); true }
                Key.Spacebar -> if (state.editable && cursor in 0 until filter.size) { select(state.keys[filter[cursor]]); true } else false
                else -> false
              }
            }
        }.focusable()) {
            if (state.snapshot.items.isEmpty()) EmptyWorkspace(if (state.busy) "正在读取音乐库" else "音乐库中暂无歌曲",
                if (state.busy) "" else "在 SPW 扫描歌曲后，点击刷新音乐库", loading = state.busy, glyph = DesktopGlyph.Library)
            else if (filter.size == 0) EmptyWorkspace("没有符合条件的歌曲", "更换关键词或清除筛选")
            else {
                LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state = list, contentPadding = PaddingValues(4.dp)) {
                    items(filter.size, key = { filter[it] }) { row ->
                        val index = filter[row]
                        val item = state.snapshot.items[index]
                        Column {
                            BatchTrackRow(item, state.keys[index] in state.selectedKeys,
                                cursor == row || item.state == LyricsBatchItemState.SEARCHING, state.editable) {
                                focus.requestFocus(); cursor = row; select(state.keys[index])
                            }
                            LyricsListDivider()
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), interactionSource = scrollbar)
            }
        }
    }
}
