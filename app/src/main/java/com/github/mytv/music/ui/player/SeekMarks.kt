package com.github.mytv.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.github.mytv.music.playback.LyricLoop
import com.github.mytv.music.ui.*

internal val LocalSeekMarks = compositionLocalOf<SeekMarks?> { null }

internal class SeekMarks(
    val recording: String,
    val lines: List<LyricLine> = emptyList(),
    val gaps: List<LongRange> = emptyList(),
    val stars: Set<Long> = emptySet(),
    val loop: LyricLoop? = null,
) {
    fun preview(ms: Long): String? {
        gaps.firstOrNull { ms in it }?.let { return "间奏 · 还剩 ${(it.last - ms) / 1000 + 1} 秒" }
        val line = lines.lastOrNull { it.timeMs <= ms } ?: return null
        val end = line.words.lastOrNull()?.takeUnless { it.estimatedEnd }?.endMs
        if (end != null && ms >= end || line.text in interludes || LyricPipeline.excludedFromSplit(line.text)) return null
        return (if (line.timeMs in stars) "★ " else "") + line.text
    }
}

private val interludes = setOf("间奏", "間奏", "[间奏]", "（间奏）", "♪", "♫", "Instrumental", "Interlude")

internal fun seekMarks(recording: String, raw: ParsedLyrics?, offset: Long, saved: List<SavedLyric>, owner: String?, loop: LyricLoop?): SeekMarks {
    if (raw == null || !raw.synced) return SeekMarks(recording)
    val lines = raw.offsetBy(offset).lines
    val times = raw.lines.associate { it.timeMs to it.text }
    val stars = saved.mapNotNullTo(mutableSetOf()) {
        if (it.owner == owner && it.song.lyricRecording(it.download) == recording && it.timeMs >= 0 && times[it.timeMs] == it.text)
            (it.timeMs + offset).coerceAtLeast(0) else null
    }
    // 普通行级歌词没有结束时间。只有明确间奏标记或实际逐字止点才画区间。
    val gaps = lines.zipWithNext().mapNotNull { (line, next) ->
        val start = when {
            line.text.trim() in interludes -> line.timeMs
            LyricPipeline.excludedFromSplit(line.text) -> null
            else -> line.words.lastOrNull()?.takeUnless { it.estimatedEnd }?.endMs
        }
        if (start != null && next.timeMs - start >= 3000) start until next.timeMs else null
    }
    return SeekMarks(recording, lines, gaps, stars, loop)
}

@Composable
internal fun BoxScope.SeekOverlay(marks: SeekMarks, duration: Long, color: Color, target: Long?) {
    val accent = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.matchParentSize()) {
        fun x(t: Long) = size.width * (t.toFloat() / duration).coerceIn(0f, 1f)
        val top = 5.dp.toPx()
        for (gap in marks.gaps) if (gap.first < duration) {
            drawLine(accent, Offset(x(gap.first), top), Offset(x(gap.last + 1), top), 3.dp.toPx(), StrokeCap.Round)
        }
        marks.loop?.takeIf { it.startMs < duration }?.let {
            val y = size.height - top
            drawLine(color, Offset(x(it.startMs), y), Offset(x(it.endMs), y), 3.dp.toPx())
            for (t in listOf(it.startMs, it.endMs)) drawLine(color, Offset(x(t), y - top), Offset(x(t), y), 2.dp.toPx())
        }
        for (t in marks.stars) if (t < duration) drawCircle(accent, 4.dp.toPx(), Offset(x(t), center.y))
    }
    val text = target?.let(marks::preview) ?: return
    val dy = with(LocalDensity.current) { -44.dp.roundToPx() }
    Popup(alignment = Alignment.TopCenter, offset = IntOffset(0, dy)) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.inverseSurface) {
            Text(text, Modifier.widthIn(max = 300.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.inverseOnSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
