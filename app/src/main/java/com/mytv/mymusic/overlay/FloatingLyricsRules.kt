package com.mytv.mymusic.overlay

import android.view.WindowManager.LayoutParams
import com.mytv.mymusic.data.FloatingLyricsDisplay
import com.mytv.mymusic.widget.PlaybackSnapshot
import com.mytv.mymusic.ui.LyricLine
import com.mytv.mymusic.ui.linearWords
import com.mytv.mymusic.ui.lyricLineEnd
import com.mytv.mymusic.widget.lyricWallDelay
import kotlinx.coroutines.flow.MutableStateFlow
import com.mytv.mymusic.widget.WidgetLyrics
import kotlin.math.pow
import kotlin.math.roundToInt

internal fun floatingLyricsWindowFlags(locked: Boolean): Int =
    LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        (if (locked) LayoutParams.FLAG_NOT_TOUCHABLE else 0)

// 仅有一个歌词窗口；系统按整窗 alpha（包括底板）判断是否允许触摸穿过。
internal fun floatingLyricsWindowAlpha(locked: Boolean, maximumObscuringOpacity: Float?): Float =
    if (locked && maximumObscuringOpacity != null) maximumObscuringOpacity.coerceIn(0f, 1f) else 1f

internal data class FloatingLyricsContent(
    val primary: String,
    /** 最多两条副行，按翻译、音译、下一句的优先级取前两条。 */
    val secondaries: List<String>,
    val playing: Boolean,
    val canControl: Boolean,
    val line: LyricLine? = null,
    val nextStartMs: Long? = null,
    /** 当前句的结束时刻（下一句 / 歌曲时长 / 行首 + 5 秒），逐字兜底按它扫完整行。 */
    val lineEndMs: Long = 0L,
) {
    val secondary: String get() = secondaries.firstOrNull().orEmpty()
}

internal fun floatingLyricsContent(
    snapshot: PlaybackSnapshot?,
    now: Long,
    display: FloatingLyricsDisplay = FloatingLyricsDisplay.Current,
    // 新版的三个独立开关；不传时沿用旧版“原文＋翻译 / 当前＋下一句”的二选一。
    showTranslation: Boolean = display == FloatingLyricsDisplay.Translation,
    showRomanization: Boolean = false,
    showNextLine: Boolean = display == FloatingLyricsDisplay.Next,
): FloatingLyricsContent {
    if (snapshot == null) {
        return FloatingLyricsContent("myMusic 悬浮歌词", listOf("还没有播放歌曲"), playing = false, canControl = false)
    }
    val lines = WidgetLyrics.lines(snapshot)
    val index = WidgetLyrics.lyricLineIndex(lines, snapshot.positionAt(now))
    val current = lines.getOrNull(index)
    val next = lines.getOrNull(index + 1)
    val primary = current?.line?.text?.trim()?.ifBlank { null } ?: snapshot.song.title.ifBlank { "未命名歌曲" }
    val lineEndMs = current?.line?.let { lyricLineEnd(it.timeMs, next?.line?.timeMs, snapshot.durationMs) } ?: 0L
    val secondaries = if (current == null) {
        listOf(WidgetLyrics.placeholder(snapshot))
    } else {
        buildList {
            if (showTranslation) current.translation.trim().takeIf { it.isNotEmpty() }?.let(::add)
            if (showRomanization) current.line.romanization.trim().takeIf { it.isNotEmpty() }?.let(::add)
            if (showNextLine) next?.line?.text?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
        }.distinct().take(2)
    }
    return FloatingLyricsContent(
        primary = primary,
        secondaries = secondaries,
        playing = snapshot.playing,
        canControl = true,
        line = current?.line,
        nextStartMs = next?.line?.timeMs,
        lineEndMs = lineEndMs,
    )
}

internal data class FloatingLyricWord(val start: Int, val end: Int, val startMs: Long, val endMs: Long)

/**
 * 当前句的逐字时间轴。有可对齐的真实逐字就清洗后用（坏字只修那个字，不否决整行）；
 * 没有、对不上或清洗后为空时，把整行按 [lineEndMs] 线性分给每个字，保证每句都有可见的扫色。
 */
internal fun floatingLyricWords(line: LyricLine?, lineEndMs: Long): List<FloatingLyricWord> {
    if (line == null) return emptyList()
    val endLimit = lineEndMs.coerceAtLeast(line.timeMs + 1)
    sanitizeLyricWords(line, endLimit)?.let { if (it.isNotEmpty()) return it }
    val text = line.text.trim()
    if (text.isEmpty()) return emptyList()
    var offset = 0
    return linearWords(text, line.timeMs, endLimit).mapNotNull { word ->
        val start = offset
        offset += word.text.length
        val end = offset
        if (start == end || word.text.isBlank()) return@mapNotNull null
        val wordEnd = word.endMs.coerceIn(word.startMs + 1, endLimit)
        FloatingLyricWord(start, end, word.startMs, wordEnd)
    }
}

/** 真实逐字清洗；文本对不上原文时返回 null，交给整行线性兜底。 */
private fun sanitizeLyricWords(line: LyricLine, lineEndMs: Long): List<FloatingLyricWord>? {
    if (line.words.isEmpty()) return null
    val source = line.words.joinToString("") { it.text }
    val text = line.text.trim()
    // 拆双语、外部排版变换后字串可能对不上原文，这时不把旧索引裁到新文字上。
    if (source.trim() != text) return null
    val trimStart = source.length - source.trimStart().length
    var offset = -trimStart
    var previousStart: Long? = null
    val ranges = ArrayList<FloatingLyricWord>(line.words.size)
    for (word in line.words) {
        val start = offset.coerceIn(0, text.length)
        offset += word.text.length
        val end = offset.coerceIn(0, text.length)
        if (start == end || word.text.isBlank()) continue
        // 坏时间戳只修这一字：倒序起点接回上一字，0 时长至少留 1ms，末尾不超过行尾。
        var startMs = previousStart?.let { maxOf(word.startMs, it) } ?: word.startMs
        var endMs = if (word.endMs > startMs) word.endMs else startMs + 1
        if (startMs >= lineEndMs) {
            startMs = lineEndMs - 1
            endMs = maxOf(endMs, startMs + 1)
        }
        endMs = endMs.coerceAtMost(lineEndMs)
        previousStart = startMs
        ranges += FloatingLyricWord(start, end, startMs, endMs)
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

/** 文字透明度取值范围；设置页滑块和悬浮窗读数共用。 */
val FLOATING_LYRICS_TEXT_ALPHA_RANGE = 10..100

fun clampFloatingLyricsTextAlpha(value: Int): Int =
    value.coerceIn(FLOATING_LYRICS_TEXT_ALPHA_RANGE.first, FLOATING_LYRICS_TEXT_ALPHA_RANGE.last)

/**
 * 只把透明度乘到文字颜色的 alpha 上；窗口 alpha 仍专门留给锁定穿透判定
 * （[floatingLyricsWindowAlpha]），两者不能混用。
 */
fun floatingLyricsTextColor(color: Int, alphaPercent: Int): Int {
    val scale = clampFloatingLyricsTextAlpha(alphaPercent) / 100f
    // 手动取 alpha 分量，避免单元测试里碰到 android.graphics.Color 的框架桩。
    val alpha = (((color ushr 24) and 0xFF) * scale).toInt().coerceIn(0, 255)
    return (alpha shl 24) or (color and 0x00FFFFFF)
}

/** 主行最多 1 行或 2 行；长句换行比横向滚动更稳。 */
val FLOATING_LYRICS_PRIMARY_MAX_LINES = 1..2

fun clampFloatingLyricsPrimaryMaxLines(value: Int): Int =
    value.coerceIn(FLOATING_LYRICS_PRIMARY_MAX_LINES.first, FLOATING_LYRICS_PRIMARY_MAX_LINES.last)

/**
 * 跟随封面时用哪份种子色。只有开关打开、取过色、并且种子确实属于当前封面时才返回；
 * 上一首的取色晚到、无封面或取色失败都返回 null，调用方回退固定色。
 */
internal fun floatingLyricsCoverSeed(
    followCoverColor: Boolean,
    seed: Int,
    seedCover: String,
    cover: String,
): Int? = seed.takeIf { followCoverColor && it != 0 && cover.isNotBlank() && seedCover == cover }

/** 当前句取色的最低相对亮度：黑底上约 8:1，叠上未唱时的 45% 透明度后仍看得清。 */
internal const val FLOATING_LYRICS_COVER_MIN_LUMINANCE = 0.35

/**
 * 把封面种子色变成当前句文字色：色相不动，过暗的颜色在线性空间里整体混白，
 * 直到相对亮度达到 [FLOATING_LYRICS_COVER_MIN_LUMINANCE]；输出恒为不透明 ARGB，
 * 透明度继续由 [floatingLyricsTextColor] 单独控制。
 */
internal fun floatingLyricsCoverTextColor(seed: Int): Int {
    fun linear(value: Int): Double {
        val v = value / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    fun encode(value: Double): Int {
        val v = value.coerceIn(0.0, 1.0)
        val s = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1.0 / 2.4) - 0.055
        return (s * 255).roundToInt().coerceIn(0, 255)
    }
    val r = linear((seed shr 16) and 0xFF)
    val g = linear((seed shr 8) and 0xFF)
    val b = linear(seed and 0xFF)
    val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
    if (luminance >= FLOATING_LYRICS_COVER_MIN_LUMINANCE) return seed or 0xFF000000.toInt()
    // 同一个混白比例乘到三个通道，亮度线性上升，色相基本不变。
    val mix = (FLOATING_LYRICS_COVER_MIN_LUMINANCE - luminance) / (1 - luminance)
    fun lift(channel: Double) = channel + (1 - channel) * mix
    return (0xFF shl 24) or
        (encode(lift(r)) shl 16) or
        (encode(lift(g)) shl 8) or
        encode(lift(b))
}
