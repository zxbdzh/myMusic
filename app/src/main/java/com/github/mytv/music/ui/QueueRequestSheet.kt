package com.github.mytv.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.github.mytv.music.playback.PlaybackService
import com.github.mytv.music.ui.charts.TvDefaultFocus
import com.github.mytv.music.ui.components.AdaptiveSheet
import com.github.mytv.music.ui.components.ListRow

@Composable
internal fun QueueRequestSheet(state: MusicUiState, model: MusicViewModel, locate: (String) -> Unit) {
    val pending by model.queueRequest.collectAsState()
    val request = pending ?: return
    val picks = remember(request, state.queueId, state.queue, state.canonicalQueue) {
        if (request.queueId != state.queueId || state.queue.size != state.canonicalQueue.size) emptyList()
        else playNextPicks(request.tracks, state.queue, state.canonicalQueue)
    }
    val queued = remember(picks) { picks.filter { it.queueIndex != null } }
    if (queued.isEmpty()) {
        LaunchedEffect(request) { model.dismissQueueRequest() }
        return
    }
    val current = remember(state.queue, state.current?.key) { state.queue.indexOfFirst { it.key == state.current?.key } }
    val revision by PlaybackService.queueOrderRevision.collectAsState()
    val ranks = remember(revision, state.queue, state.shuffle) {
        val order = if (state.shuffle) PlaybackService.shuffleOrderFor(state.queue) else null
        queueRanks(state.queue.size, state.shuffle, order)
    }
    val mode = when {
        state.shuffle -> "随机播放"
        state.repeat == com.github.mytv.music.data.RepeatMode.All -> "列表循环"
        else -> "顺序播放"
    }
    fun position(index: Int) = queuePosition(ranks, current, index, state.repeat)
    val batch = picks.size > 1
    val fresh = picks.size - queued.size
    var selected by remember(request) { mutableStateOf<String?>(null) }
    val pick = if (batch) queued.find { it.track.id == selected } else queued.first()
    val index = pick?.queueIndex
    val focus = remember { FocusRequester() }
    TvDefaultFocus(focus, index)
    AdaptiveSheet(
        onDismiss = model::dismissQueueRequest,
        title = pick?.track?.title ?: "已有 ${queued.size} 首在队列里",
        subtitle = if (index != null) "已在队列 · $mode · ${position(index)}" else "$mode · 点歌曲查看操作",
    ) {
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 520.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (index != null) {
                val track = requireNotNull(pick).track
                val playing = current == index
                val count = (if (playing) 2 else 3) + (if (batch) 1 else 0)
                item {
                    ListRow("在队列中定位", 0, count, {
                        model.dismissQueueRequest()
                        locate(state.queue[index].key)
                    }, Modifier.focusRequester(focus), icon = Icons.AutoMirrored.Filled.QueueMusic)
                }
                if (!playing) item {
                    ListRow("移到下一首", 1, count, { model.confirmQueue(request, track, next = true) },
                        icon = Icons.Filled.QueuePlayNext, showChevron = false)
                }
                item {
                    ListRow(if (playing && state.playing) "正在播放" else "立即播放", if (playing) 1 else 2, count,
                        if (playing && state.playing) null else ({ model.confirmQueue(request, track) }),
                        icon = Icons.Filled.PlayArrow, showChevron = false)
                }
                if (batch) item {
                    ListRow("返回所选歌曲", count - 1, count, { selected = null })
                }
            } else {
                if (fresh > 0) item {
                    ListRow("只加入 $fresh 首新歌", 0, 2, { model.confirmQueue(request) }, Modifier.focusRequester(focus),
                        icon = Icons.AutoMirrored.Filled.QueueMusic, showChevron = false,
                        summary = if (request.next) "从下一首开始播放" else "已有歌曲保留原位")
                }
                item {
                    ListRow("按列表顺序从下一首播放", if (fresh > 0) 1 else 0, if (fresh > 0) 2 else 1, { model.confirmQueue(request, next = true) },
                        if (fresh == 0) Modifier.focusRequester(focus) else Modifier,
                        icon = Icons.Filled.QueuePlayNext, showChevron = false, summary = "移动已有歌曲，跳过当前歌曲")
                }
                itemsIndexed(queued) { i, entry ->
                    val at = requireNotNull(entry.queueIndex)
                    ListRow(state.queue[at].title, i, queued.size, { selected = entry.track.id }, summary = position(at))
                }
            }
        }
    }
}
