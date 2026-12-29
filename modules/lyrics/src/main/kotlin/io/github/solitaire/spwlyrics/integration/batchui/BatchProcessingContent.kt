package io.github.solitaire.spwlyrics.integration.batchui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.*
import io.github.solitaire.spwlyrics.application.LyricsBatchItemState
import io.github.solitaire.spwlyrics.application.LyricsBatchState
import io.github.solitaire.spwlyrics.integration.composeui.*
import io.github.solitaire.spwlyrics.integration.workspace.*

@OptIn(UnstableSaltUiApi::class)
@Composable
internal fun BatchProcessingContent(controller: BatchProcessingController) {
    val state = controller.state
    var search by remember(controller) { mutableStateOf("") }
    var tab by remember(controller) { mutableStateOf(BatchTab.ALL) }
    val filter = remember(state.snapshot.items, tab, search) {
        BatchTrackFilter(state.snapshot.items, tab, search)
    }
    val filtered = tab != BatchTab.ALL || search.isNotBlank()
    val summary = remember(state.snapshot, state.selectedKeys) { BatchProgressSummary.from(state) }
    Column(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.F5) { controller.refresh(); true } else false
    }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopButton(if (state.snapshot.state in listOf(LyricsBatchState.COMPLETED, LyricsBatchState.CANCELLED)) "重新处理" else "开始处理",
                controller::start, enabled = state.editable && state.selectedKeys.isNotEmpty(), primary = !state.active, loading = state.busy)
            if (state.active) {
                DesktopButton(if (state.snapshot.state == LyricsBatchState.PAUSED) "继续处理" else "暂停", controller::pauseOrResume,
                    enabled = !state.busy, primary = true)
                DesktopButton("停止", controller::stop, enabled = !state.busy)
            }
            DesktopButton("重试失败项", controller::retry,
                enabled = state.editable && state.snapshot.items.any { it.state == LyricsBatchItemState.FAILED })
            DesktopButton("刷新音乐库", controller::refresh, enabled = state.editable, glyph = DesktopGlyph.Refresh)
        }
        BatchProgressPanel(state, summary, Modifier.fillMaxWidth())
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("已选 ${summary.selected} / ${state.snapshot.items.size} 首", Modifier.padding(vertical = 8.dp), color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
            DesktopCheck(state.includeCached, { controller.includeCached(!state.includeCached) }, state.editable, "重新处理已有缓存")
            DesktopButton(if (filtered) "仅选筛选结果" else "全选", { controller.selectVisible(filter, state.snapshot) },
                enabled = state.editable && filter.size > 0)
            DesktopButton("取消全选", controller::clearSelection, enabled = state.editable && state.selectedKeys.isNotEmpty())
        }
        if (state.error || state.busy && state.keys.isEmpty()) LyricsStatus(state.message, state.error)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            DesktopField(search, { search = it }, Modifier.weight(1f), placeholder = "搜索歌名、艺术家或专辑", glyph = DesktopGlyph.Search)
            if (filtered) DesktopButton("清除筛选", { search = ""; tab = BatchTab.ALL })
        }
        LyricsTabs(BatchTab.entries.map { "${it.title} ${filter.count(it)}" }, tab.ordinal,
            { tab = BatchTab.entries[it] }, compact = true)
        key(tab, search) {
            BatchTrackList(state, filter, controller::select, Modifier.weight(1f).fillMaxWidth())
        }
    }
}
