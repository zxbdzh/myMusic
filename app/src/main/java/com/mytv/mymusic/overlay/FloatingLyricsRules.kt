package com.mytv.mymusic.overlay

import android.view.WindowManager.LayoutParams
import com.mytv.mymusic.data.FloatingLyricsDisplay
import com.mytv.mymusic.widget.PlaybackSnapshot
import com.mytv.mymusic.ui.LyricLine
import com.mytv.mymusic.widget.lyricWallDelay
import kotlinx.coroutines.flow.MutableStateFlow
import com.mytv.mymusic.widget.WidgetLyrics

internal fun floatingLyricsWindowFlags(locked: Boolean): Int =
    LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        (if (locked) LayoutParams.FLAG_NOT_TOUCHABLE else 0)

// 仅有一个歌词窗口；系统按整窗 alpha（包括底板）判断是否允许触摸穿过。
internal fun floatingLyricsWindowAlpha(locked: Boolean, maximumObscuringOpacity: Float?): Float =
    if (locked && maximumObscuringOpacity != null) maximumObscuringOpacity.coerceIn(0f, 1f) else 1f

internal data class FloatingLyricsContent(
    val primary: String,
    val secondary: String,
    val playing: Boolean,
    val canControl: Boolean,
    val line: LyricLine? = null,
    val nextStartMs: Long? = null,
)

internal fun floatingLyricsContent(
    snapshot: PlaybackSnapshot?,
    now: Long,
    display: FloatingLyricsDisplay = FloatingLyricsDisplay.Current,
): FloatingLyricsContent {
    if (snapshot == null) {
        return FloatingLyricsContent("myMusic 悬浮歌词", "还没有播放歌曲", playing = false, canControl = false)
    }
    val lines = WidgetLyrics.lines(snapshot)
    val index = WidgetLyrics.lyricLineIndex(lines, snapshot.positionAt(now))
    val current = lines.getOrNull(index)
    val next = lines.getOrNull(index + 1)
    val primary = current?.line?.text?.trim()?.ifBlank { null } ?: snapshot.song.title.ifBlank { "未命名歌曲" }
    val secondary = when {
        current == null -> WidgetLyrics.placeholder(snapshot)
        display == FloatingLyricsDisplay.Translation -> current.translation.trim()
        display == FloatingLyricsDisplay.Next -> next?.line?.text?.trim().orEmpty()
        else -> ""
    }
    return FloatingLyricsContent(primary, secondary, snapshot.playing, true, current?.line, next?.line?.timeMs)
}

internal data class FloatingLyricWord(val start: Int, val end: Int, val startMs: Long, val endMs: Long)

internal fun floatingLyricWords(line: LyricLine?): List<FloatingLyricWord> {
    if (line == null || line.words.isEmpty()) return emptyList()
    val source = line.words.joinToString("") { it.text }
    val text = source.trim()
    // 排版变换后的字串必须能对齐原文，否则不把旧索引裁到新文字上。
    if (text != line.text.trim()) return emptyList()
    val trimStart = source.length - source.trimStart().length
    var offset = -trimStart
    var previousStart = Long.MIN_VALUE
    val ranges = ArrayList<FloatingLyricWord>(line.words.size)
    for (word in line.words) {
        val start = offset.coerceIn(0, text.length)
        offset += word.text.length
        val end = offset.coerceIn(0, text.length)
        if (start == end || word.text.isBlank()) continue
        if (word.endMs <= word.startMs || word.startMs < previousStart) return emptyList()
        previousStart = word.startMs
        ranges += FloatingLyricWord(start, end, word.startMs, word.endMs)
    }
    return ranges
}

internal fun lyricWordProgress(startMs: Long, endMs: Long, positionMs: Long): Float =
    ((positionMs - startMs).toFloat() / (endMs - startMs).coerceAtLeast(1)).coerceIn(0f, 1f)

/** 只有字正在填色时按约 30 帧刷新；间奏直接等下一句、下一字或时长上限。 */
internal fun floatingLyricsRefreshDelay(
    snapshot: PlaybackSnapshot?,
    now: Long,
    nextStartMs: Long?,
    words: List<FloatingLyricWord>,
): Long? {
    if (snapshot?.playing != true) return null
    val position = snapshot.positionAt(now)
    if (snapshot.durationMs > 0 && position >= snapshot.durationMs) return null
    val nextWord = words.firstOrNull { it.endMs > position }
    val nextWordFrame = nextWord?.let { if (it.startMs > position) it.startMs else position + 1 }
    val target = listOfNotNull(nextStartMs, nextWordFrame).minOrNull() ?: return null
    val bounded = if (snapshot.durationMs > 0) target.coerceAtMost(snapshot.durationMs) else target
    return lyricWallDelay(bounded - position, snapshot.speed).coerceAtLeast(32L)
}

internal fun floatingLyricsServiceAllowed(television: Boolean, enabled: Boolean, hasPermission: Boolean): Boolean =
    !television && enabled && hasPermission

/** 权限失效时立即清除共享挂窗状态；调用方只需同步关闭持久开关并停止服务。 */
internal suspend fun stopFloatingLyricsForRevokedPermission(
    hasPermission: Boolean,
    overlayAttached: MutableStateFlow<Boolean>,
    saveEnabled: suspend (Boolean) -> Unit,
): Boolean {
    if (hasPermission) return false
    overlayAttached.value = false
    saveEnabled(false)
    return true
}

internal val FLOATING_LYRICS_WIDTH_RANGE = 50..95

internal fun floatingLyricsWidth(safeWidth: Int, percent: Int, controlsWidth: Int): Int =
    (safeWidth * percent.coerceIn(FLOATING_LYRICS_WIDTH_RANGE) / 100).coerceIn(controlsWidth.coerceAtMost(safeWidth), safeWidth)

internal data class FloatingLyricsPosition(val x: Int, val y: Int)

// 旧版只存了一个绝对坐标，通过当时 90% 的宽度推断方向，避免两个方向共享同一个旧位置。
internal fun legacyFloatingLyricsOrientation(width: Int, screenWidth: Int, screenHeight: Int): Boolean =
    kotlin.math.abs(width - minOf(screenWidth, screenHeight) * 9 / 10) <=
        kotlin.math.abs(width - maxOf(screenWidth, screenHeight) * 9 / 10)

/** 整根悬浮条都留在屏幕里；悬浮条比屏幕还宽 / 高时贴左上，不出现负的可拖范围。 */
internal fun clampFloatingLyricsPosition(
    x: Int,
    y: Int,
    viewWidth: Int,
    viewHeight: Int,
    screenWidth: Int,
    screenHeight: Int,
): FloatingLyricsPosition {
    val maxX = (screenWidth - viewWidth).coerceAtLeast(0)
    val maxY = (screenHeight - viewHeight).coerceAtLeast(0)
    return FloatingLyricsPosition(x.coerceIn(0, maxX), y.coerceIn(0, maxY))
}

/**
 * 桌面歌词字号倍率的取值范围：设置里的滑块、写进设置时的夹紧、悬浮窗读数时都用它，
 * 所以设置页显示的字号和悬浮窗实际画出来的字号永远一致。
 */
val FLOATING_LYRICS_FONT_SCALE_RANGE = 0.7f..1.8f

fun clampFloatingLyricsFontScale(value: Float): Float =
    value.coerceIn(FLOATING_LYRICS_FONT_SCALE_RANGE.start, FLOATING_LYRICS_FONT_SCALE_RANGE.endInclusive)

/** 当前句的字号（sp）：基准 20sp 乘倍率。 */
fun floatingLyricsPrimaryTextSize(fontScale: Float): Float = 20f * clampFloatingLyricsFontScale(fontScale)

/** 下面那行（翻译 / 下一句）的字号（sp）：基准 13sp 乘同一个倍率，比例不变。 */
fun floatingLyricsSecondaryTextSize(fontScale: Float): Float = 13f * clampFloatingLyricsFontScale(fontScale)
