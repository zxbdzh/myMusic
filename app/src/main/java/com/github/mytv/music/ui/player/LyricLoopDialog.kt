package com.github.mytv.music.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.mytv.music.playback.LyricLoop
import com.github.mytv.music.playback.lyricLoop
import com.github.mytv.music.ui.LyricLine
import com.github.mytv.music.ui.LyricsParser
import com.github.mytv.music.ui.components.AppAlertDialog
import com.github.mytv.music.ui.components.FocusSurface
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.components.TextButton
import com.github.mytv.music.ui.components.requestFocusWithRetry
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.formatTime

internal val LocalLyricLoopRequest = compositionLocalOf<(() -> Unit)?> { null }

private fun LyricLoop.label(): String {
    val numbers = if (lines.first == lines.last) "${lines.first + 1}" else "${lines.first + 1}–${lines.last + 1}"
    return "第${numbers}句  ·  ${formatTime(startMs)} – ${formatTime(endMs)}"
}

@Composable
internal fun LyricLoopBar(loop: LyricLoop, edit: (() -> Unit)?, stop: () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { edit?.invoke() }, enabled = edit != null, modifier = Modifier.weight(1f).tvFocusRing()) {
            Icon(Icons.Filled.Repeat, "歌词循环中", Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(loop.label(), style = MaterialTheme.typography.labelLarge)
        }
        TextButton(onClick = stop, modifier = Modifier.tvFocusRing()) { Text("退出循环") }
    }
}

@Composable
internal fun LyricLoopDialog(
    key: String,
    lines: List<LyricLine>,
    duration: Long,
    position: Long,
    current: LyricLoop?,
    start: (LyricLoop) -> Boolean,
    dismiss: () -> Unit,
) {
    val initial = remember(lines) { (current?.lines?.first ?: LyricsParser.activeLineIndex(lines, position)).coerceIn(lines.indices) }
    var first by remember(lines) { mutableIntStateOf(initial) }
    var last by remember(lines) { mutableStateOf<Int?>(current?.lines?.last ?: initial) }
    var failed by remember { mutableStateOf(false) }
    val range = lyricLoop(key, lines, first, last ?: first, duration)
    val focus = remember { FocusRequester() }
    val confirm = remember { FocusRequester() }
    val tv = LocalAppWindow.current.isTv
    val colors = MaterialTheme.colorScheme
    AppAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("歌词循环") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when {
                    failed -> "当前歌曲暂时无法跳转"
                    range == null -> "这句没有可用的结束时间"
                    tv && last == null -> "再选结束句，或按右键循环这一句"
                    tv -> "选一句或起止句，按右键前往开始循环"
                    last == null -> "直接循环这一句，或再选结束句"
                    else -> "选一句循环，或依次点选起止句"
                })
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 340.dp).weight(1f, fill = false),
                    state = rememberLazyListState(initial),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    itemsIndexed(lines) { index, line ->
                        val marked = range?.lines?.contains(index) == true
                        val edge = index == first || index == last
                        FocusSurface(
                            onClick = {
                                failed = false
                                if (last == null && index != first) {
                                    last = index
                                } else {
                                    first = index
                                    last = null
                                }
                            },
                            modifier = Modifier.fillMaxWidth().semantics { selected = marked }
                                // 长歌词无需逐行走到列表末尾才能确认。
                                .focusProperties { if (tv && range != null) right = confirm }
                                .then(if (index == initial) Modifier.focusRequester(focus) else Modifier),
                            shape = RoundedCornerShape(12.dp),
                            color = if (marked) colors.primaryContainer else Color.Transparent,
                            contentColor = if (marked) colors.onPrimaryContainer else colors.onSurface,
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(formatTime(line.timeMs), style = MaterialTheme.typography.labelMedium)
                                Spacer(Modifier.width(12.dp))
                                Text(line.text, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (marked && edge) Text(when {
                                    first == last || last == null -> "单句"
                                    index == range?.lines?.first -> "起"
                                    else -> "止"
                                }, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                if (range != null) Text(range.label(), color = colors.primary, style = MaterialTheme.typography.labelLarge)
            }
            if (tv) LaunchedEffect(Unit) { focus.requestFocusWithRetry() }
        },
        dismissButton = { TextButton(onClick = dismiss, modifier = Modifier.tvFocusRing()) { Text("取消") } },
        confirmButton = {
            TextButton(onClick = {
                if (range != null && start(range)) dismiss() else failed = true
            }, enabled = range != null, modifier = Modifier.focusRequester(confirm).tvFocusRing()) { Text("开始循环") }
        },
    )
}
