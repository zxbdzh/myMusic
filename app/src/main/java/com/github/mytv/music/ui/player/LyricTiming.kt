package com.github.mytv.music.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.mytv.music.ui.LyricLine
import com.github.mytv.music.ui.LyricsParser
import com.github.mytv.music.ui.ParsedLyrics
import com.github.mytv.music.ui.components.AppAlertDialog
import com.github.mytv.music.ui.components.FocusSurface
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.components.OutlinedButton
import com.github.mytv.music.ui.components.TextButton
import com.github.mytv.music.ui.components.requestFocusWithRetry
import com.github.mytv.music.ui.components.tvFocusRing
import kotlin.math.abs

private const val LIMIT_MS = 30_000L

internal class LyricTiming(initialMs: Long, private val save: (Long) -> Unit) {
    var offsetMs by mutableLongStateOf(initialMs)
        private set
    var previousMs by mutableStateOf<Long?>(null)
        private set
    var alignedLine by mutableStateOf<LyricLine?>(null)
        private set

    // 用原始句首算绝对偏移。已平移的时间可能被截到 0，无法反推出原始时间。
    fun align(original: LyricLine, positionMs: Long): Boolean {
        val offset = positionMs - original.timeMs
        if (offset !in -LIMIT_MS..LIMIT_MS) return false
        change(offset)
        alignedLine = original
        return true
    }

    fun adjust(delta: Long) = change((offsetMs + delta).coerceIn(-LIMIT_MS, LIMIT_MS))
    fun reset() = change(0L)
    fun undo() {
        previousMs?.let { change(it, undo = true) }
    }

    private fun change(next: Long, undo: Boolean = false) {
        if (next == offsetMs) return
        previousMs = if (undo) null else offsetMs
        alignedLine = null
        offsetMs = next
        save(next)
    }
}

private fun fraction(ms: Long) = (ms % 1000).toString().padStart(3, '0').trimEnd('0').ifEmpty { "0" }
private fun seconds(ms: Long) = "${ms / 1000}.${fraction(ms)}"
private fun timestamp(ms: Long) = "${LyricsParser.formatTime(ms)}.${fraction(ms)}"

internal fun lyricOffsetLabel(ms: Long) = when {
    ms > 0 -> "延后 ${seconds(ms)} 秒"
    ms < 0 -> "提前 ${seconds(-ms)} 秒"
    else -> "无偏移"
}

@Composable
internal fun LyricOffsetDialog(
    timing: LyricTiming?,
    lyrics: ParsedLyrics?,
    position: State<Long>,
    playing: Boolean,
    currentPosition: () -> Long?,
    onDismiss: () -> Unit,
) {
    val offset = timing?.offsetMs ?: 0L
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("歌词延迟", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (timing != null) Text(lyricOffsetLabel(offset), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (timing == null) {
                    Text("暂时无法调整这首歌")
                    return@Column
                }
                val lines = lyrics?.takeIf { it.synced }?.lines
                var error by remember(lines, offset) { mutableStateOf<String?>(null) }
                // 小横屏滚到末句或微调按钮时，播放位置和校验提示仍需完整可见。
                when {
                    lyrics == null -> Text("正在加载歌词…")
                    lines == null -> Text("没有带时间的歌词，无法选句对齐")
                    else -> {
                        Text("点选正在唱的一句，对齐到当前播放位置", style = MaterialTheme.typography.bodyMedium)
                        val status = if (playing) "播放中" else "已暂停"
                        val colors = MaterialTheme.colorScheme
                        Text(error ?: "$status · ${timestamp(position.value)}", style = MaterialTheme.typography.labelLarge,
                            color = if (error == null) colors.primary else colors.error)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (lines != null) LyricAlignmentList(lines, timing, position) { line ->
                        val now = currentPosition()
                        error = when {
                            now == null -> "播放位置不可用，请稍后再试"
                            !timing.align(line, now) -> "相差超过 30 秒，请重新选句"
                            else -> null
                        }
                    }
                    Text("手动微调 · 仅对当前录音生效", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OffsetButtons(listOf(-1000L, -500L, -100L), timing::adjust)
                    OffsetButtons(listOf(100L, 500L, 1000L), timing::adjust)
                }
            }
        },
        dismissButton = {
            if (timing != null) Row {
                TextButton(onClick = timing::undo, enabled = timing.previousMs != null, modifier = Modifier.tvFocusRing(CircleShape)) { Text("撤销") }
                TextButton(onClick = timing::reset, enabled = offset != 0L, modifier = Modifier.tvFocusRing(CircleShape)) { Text("重置") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.tvFocusRing(CircleShape)) { Text("完成") } },
    )
}

@Composable
private fun LyricAlignmentList(
    lines: List<LyricLine>,
    timing: LyricTiming,
    position: State<Long>,
    onSelect: (LyricLine) -> Unit,
) {
    val initial = remember(lines) { LyricsParser.activeLineIndex(lines, position.value - timing.offsetMs) }
    val list = rememberLazyListState((initial - 1).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    if (LocalAppWindow.current.isTv) LaunchedEffect(list) { focus.requestFocusWithRetry() }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp), state = list) {
        itemsIndexed(lines) { index, line ->
            val chosen = timing.alignedLine == line
            FocusSurface(
                onClick = { onSelect(line) },
                modifier = Modifier.fillMaxWidth().padding(4.dp)
                    .then(if (index == initial) Modifier.focusRequester(focus) else Modifier)
                    .tvFocusRing(shape, scale = 1f),
                shape = shape,
                color = if (chosen) colors.primaryContainer else Color.Transparent,
                contentColor = if (chosen) colors.onPrimaryContainer else colors.onSurface,
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(timestamp(line.timeMs), style = MaterialTheme.typography.labelMedium)
                    Text(line.text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun OffsetButtons(deltas: List<Long>, adjust: (Long) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (delta in deltas) {
            OutlinedButton(
                onClick = { adjust(delta) },
                modifier = Modifier.tvFocusRing(CircleShape),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text((if (delta > 0) "+" else "−") + seconds(abs(delta)) + "s")
            }
        }
    }
}
