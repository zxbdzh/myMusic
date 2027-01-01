package com.github.mytv.music.playback

import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.github.mytv.music.data.Song
import com.github.mytv.music.listening.isChapter
import com.github.mytv.music.ui.LyricLine
import com.github.mytv.music.ui.ParsedLyrics
import com.github.mytv.music.ui.offsetBy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class LyricLoop(val key: String, val lines: IntRange, val startMs: Long, val endMs: Long) {
    operator fun contains(positionMs: Long) = positionMs in startMs until endMs
}

private fun loopLineIndices(song: Song, lyrics: ParsedLyrics): List<Int> =
    if (song.isLive || song.isChapter || !lyrics.synced) emptyList()
    // 负偏移可能把多句压到零点，不能生成零时长的循环。
    else lyrics.lines.indices.filter { lyrics.lines[it].text.isNotBlank() }.distinctBy { lyrics.lines[it].timeMs }

internal fun loopLines(song: Song, lyrics: ParsedLyrics): List<LyricLine> =
    loopLineIndices(song, lyrics).map(lyrics.lines::get)

internal fun lyricLoop(key: String, lines: List<LyricLine>, first: Int, last: Int, duration: Long): LyricLoop? {
    val range = minOf(first, last)..maxOf(first, last)
    val start = lines.getOrNull(range.first)?.timeMs ?: return null
    val lastStart = lines.getOrNull(range.last)?.timeMs ?: return null
    val next = lines.getOrNull(range.last + 1)?.timeMs
    val end = if (duration > 0) minOf(next ?: duration, duration) else next ?: return null
    if (start < 0 || end <= lastStart || end <= start) return null
    return LyricLoop(key, range, start, end)
}

internal fun LyricLoop.withOffset(song: Song, lyrics: ParsedLyrics, from: Long, to: Long, duration: Long): LyricLoop? {
    val before = lyrics.offsetBy(from)
    val old = loopLineIndices(song, before)
    if (lyricLoop(song.key, old.map(before.lines::get), lines.first, lines.last, duration) != this) return null
    // 按原文行号匹配，避免重复歌词或零点合并后按旧序号选到别句。
    val after = lyrics.offsetBy(to)
    val updated = loopLineIndices(song, after)
    val first = updated.indexOf(old[lines.first])
    val last = updated.indexOf(old[lines.last])
    if (first < 0 || last - first != lines.last - lines.first) return null
    return lyricLoop(key, updated.map(after.lines::get), first, last, duration)
}

/** 跟随服务的主播放器，离开歌词页也能继续。队列、随机和单曲循环设置始终不改。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class LyricLoopController(private val sleepTimer: SleepTimer) : Player.Listener {
    private val current = MutableStateFlow<LyricLoop?>(null)
    val state = current.asStateFlow()
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val boundary = Runnable { checkPosition() }

    fun attach(next: ExoPlayer?) {
        stop()
        player = next
    }

    fun start(loop: LyricLoop): Boolean {
        val p = player ?: return false
        if (p.currentMediaItem?.mediaId != loop.key || p.isCurrentMediaItemLive || !p.isCurrentMediaItemSeekable ||
            (p.duration > 0 && loop.startMs >= p.duration)) return false
        if (current.value == null) p.addListener(this)
        current.value = loop
        sleepTimer.lyricLoopActive = true
        p.seekTo(loop.startMs)
        p.play()
        checkPosition()
        return true
    }

    fun adjustOffset(song: Song, lyrics: ParsedLyrics?, from: Long, to: Long) {
        val loop = current.value ?: return
        if (loop.key != song.key || from == to) return
        val p = player ?: return stop()
        if (p.currentMediaItem?.mediaId != loop.key || lyrics == null) return stop()
        val updated = loop.withOffset(song, lyrics, from, to, p.duration) ?: return stop()
        current.value = updated
        // 先更新范围再定位，避免被当成拖出循环。调延迟不能解除暂停。
        if (p.currentPosition !in updated) p.seekTo(updated.startMs)
        checkPosition()
    }

    fun stop() {
        if (current.value == null) return
        current.value = null
        player?.removeListener(this)
        handler.removeCallbacks(boundary)
        sleepTimer.lyricLoopActive = false
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = stop()

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        val loop = current.value ?: return
        if (reason == Player.DISCONTINUITY_REASON_SEEK && newPosition.positionMs !in loop) stop()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        // 只有曲尾保护触发的暂停才续播，用户暂停、丢焦点和定时暂停都不抢播。
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
            val loop = current.value ?: return
            player?.seekTo(loop.startMs)
            player?.play()
        }
    }

    override fun onEvents(player: Player, events: Player.Events) = checkPosition()

    private fun checkPosition() {
        handler.removeCallbacks(boundary)
        val loop = current.value ?: return
        val p = player ?: return
        if (p.currentMediaItem?.mediaId != loop.key) return stop()
        if (p.playbackState == Player.STATE_ENDED && p.playWhenReady) {
            p.seekTo(loop.startMs)
            return
        }
        // 末句只由曲尾事件接管，避免定时回跳和曲尾暂停在同一帧各 seek 一次。
        if (!p.isPlaying || (p.duration > 0 && loop.endMs >= p.duration)) return
        // 变速、暂停、缓冲、跳转都会重新排期。唤醒时按媒体时间复查，避免用墙钟提前跳回。
        val left = loop.endMs - p.currentPosition
        if (left <= 0) p.seekTo(loop.startMs)
        else handler.postDelayed(boundary, (left / p.playbackParameters.speed).toLong().coerceAtLeast(1L))
    }
}
