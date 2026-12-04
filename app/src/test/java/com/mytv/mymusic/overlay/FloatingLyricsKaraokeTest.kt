package com.mytv.mymusic.overlay

import com.mytv.mymusic.data.FloatingLyricsDisplay
import com.mytv.mymusic.data.Song
import com.mytv.mymusic.ui.LyricLine
import com.mytv.mymusic.ui.LyricWord
import com.mytv.mymusic.widget.PlaybackSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingLyricsKaraokeTest {
    private val track = PlaybackSnapshot(
        song = Song(id = "1", name = "测试歌曲", artist = "测试", source = "test"),
        index = 0, queueSize = 2, playing = true, live = true,
        positionMs = 1_400, anchorAt = 100, durationMs = 10_000, lyricsReady = true,
        lyrics = """
            [offset:200]
            [00:01.000]<00:01.000>Hi 你</00:02.000><00:02.000>好</00:02.500>
            [00:01.000]你好！
            [00:04.000]下一句
        """.trimIndent(),
    )

    @Test
    fun parsedOffsetAppliesOnceAndTranslationHasNoWordTiming() {
        val content = floatingLyricsContent(track, 100, FloatingLyricsDisplay.Translation)
        assertEquals("Hi 你好", content.primary)
        assertEquals("你好！", content.secondary)
        assertEquals(4_200L, content.nextStartMs)
        assertEquals(
            listOf(FloatingLyricWord(0, 4, 1_200, 2_200), FloatingLyricWord(4, 5, 2_200, 2_700)),
            floatingLyricWords(content.line, content.lineEndMs),
        )
    }

    @Test
    fun pauseFreezesResumeUsesSpeedAndBackwardSeekRewindsTheHighlight() {
        val content = floatingLyricsContent(track, 100)
        val word = floatingLyricWords(content.line, content.lineEndMs).first()
        fun progress(snapshot: PlaybackSnapshot, now: Long) =
            lyricWordProgress(word.startMs, word.endMs, snapshot.positionAt(now))

        val paused = track.copy(playing = false)
        assertEquals(0.2f, progress(paused, 8_000), 0.001f)
        val resumed = paused.copy(playing = true, anchorAt = 8_000, speed = 2f)
        assertEquals(0.8f, progress(resumed, 8_300), 0.001f)
        val seeked = resumed.copy(positionMs = 600, anchorAt = 8_300)
        assertEquals(0f, progress(seeked, 8_300), 0f)
    }

    @Test
    fun plainLinesAndUnloadedNewSongUseLinearFallbackOnlyWhenThereIsALine() {
        val next = floatingLyricsContent(track.copy(positionMs = 4_300), 100)
        assertEquals("下一句", next.primary)
        // 普通 LRC 没有真实逐字，也要按整行时长扫色，而不是静态整行。
        val fallback = floatingLyricWords(next.line, next.lineEndMs)
        assertTrue(fallback.isNotEmpty())
        assertEquals(0, fallback.first().start)
        assertEquals("下一句".length, fallback.last().end)
        assertEquals(next.line!!.timeMs, fallback.first().startMs)
        assertTrue(fallback.last().endMs <= next.lineEndMs)
        assertTrue(fallback.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })

        val newTrack = track.copy(song = track.song.copy(id = "2", name = "新歌"), lyricsReady = false, lyrics = "")
        val loading = floatingLyricsContent(newTrack, 100)
        assertEquals("新歌", loading.primary)
        assertTrue(floatingLyricWords(loading.line, loading.lineEndMs).isEmpty())
        assertTrue(floatingLyricWords(null, 0).isEmpty())
    }

    @Test
    fun badWordTimestampsRepairOnlyTheBadWord() {
        val line = LyricLine(
            100, "ABC",
            listOf(
                LyricWord(100, 200, "A"),
                LyricWord(300, 300, "B"), // 0 时长
                LyricWord(250, 400, "C"), // 起点倒序
            ),
        )
        val words = floatingLyricWords(line, 1_000)
        assertEquals(3, words.size)
        assertEquals(300, words[1].startMs)
        assertTrue(words[1].endMs > words[1].startMs)
        assertTrue(words[2].startMs >= words[1].startMs)
    }

    @Test
    fun mismatchedWordsAndTrackEndFallBackInsteadOfVanishing() {
        // 逐字文本对不上原文时不能整行放弃，改用整行估算。
        val mismatched = LyricLine(100, "A", listOf(LyricWord(100, 200, "B")))
        assertEquals(1, floatingLyricWords(mismatched, 1_000).size)

        // 最后一句的逐字结束时间被歌曲时长夹住，不会唱到歌结束后还半亮。
        val last = LyricLine(9_500, "最后一句")
        val words = floatingLyricWords(last, 10_000)
        assertTrue(words.isNotEmpty())
        assertTrue(words.last().endMs <= 10_000)
    }

    @Test
    fun renderOnlyWakesForActiveWordsAndScheduledBoundaries() {
        val content = floatingLyricsContent(track, 100)
        val words = floatingLyricWords(content.line, content.lineEndMs)
        assertEquals(32L, floatingLyricsRefreshDelay(track, 100, 4_200, words))
        assertEquals(300L, floatingLyricsRefreshDelay(track.copy(positionMs = 600, speed = 2f), 100, 4_200, words))
        assertEquals(1_400L, floatingLyricsRefreshDelay(track.copy(speed = 2f), 100, 4_200, emptyList()))
        assertNull(floatingLyricsRefreshDelay(track.copy(playing = false), 100, 4_200, words))
        assertNull(floatingLyricsRefreshDelay(track, 100, null, emptyList()))
        assertNull(floatingLyricsRefreshDelay(track.copy(positionMs = 10_000), 100, null, words))
    }
}
