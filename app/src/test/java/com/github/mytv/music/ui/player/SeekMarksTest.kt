package com.github.mytv.music.ui.player

import com.github.mytv.music.data.Song
import com.github.mytv.music.playback.LyricLoop
import com.github.mytv.music.ui.*
import org.junit.Assert.*
import org.junit.Test

class SeekMarksTest {
    private val song = Song(id = "a", source = "demo")
    private val raw = LyricsParser.parse("[00:02.00]北风[00:05.00]\n[00:15.00]归途\n[00:24.00]间奏\n[00:35.00]晴天")
    private val star = SavedLyric("a", song, 2000, "北风", "", 0)
    private val loop = LyricLoop(song.key, 0..1, 3500, 25500)
    private val marks = seekMarks(song.key, raw, 1500, listOf(star, star), "a", loop)

    @Test fun calibratedOverlap() {
        assertEquals(setOf(3500L), marks.stars)
        assertEquals(3500L, marks.loop!!.startMs)
        assertNull(marks.preview(3499))
        assertEquals("★ 北风", marks.preview(3500))
        assertEquals("间奏 · 还剩 10 秒", marks.preview(6500))
        assertEquals("间奏 · 还剩 1 秒", marks.preview(16499))
        assertEquals("归途", marks.preview(16500))
        assertEquals("间奏 · 还剩 11 秒", marks.preview(25500))
    }
    @Test fun noGuessedEnd() {
        val input = LyricsParser.parse("[00:01.00]晴[00:02.00]天\n[00:20.00]远方\n[00:45.00]归途")
        assertTrue(seekMarks(song.key, input, 0, emptyList(), null, null).gaps.isEmpty())
    }
    @Test fun songAndSourceChange() {
        for (key in listOf("demo:b", song.lyricRecording("v2"))) {
            assertTrue(seekMarks(key, raw, 0, listOf(star), "a", null).stars.isEmpty())
        }
        assertTrue(seekMarks(song.key, raw, 0, listOf(star), "b", null).stars.isEmpty())
        assertTrue(seekMarks(song.key, raw, 0, listOf(star.copy(text = "改词")), "a", null).stars.isEmpty())
    }
    @Test fun noStaleInformation() {
        for (input in listOf(null, LyricsParser.parse("纯文本"))) {
            val empty = seekMarks(song.key, input, 0, listOf(star), "a", loop)
            assertNull(empty.preview(5000))
            assertNull(empty.loop)
            assertTrue(empty.stars.isEmpty() && empty.gaps.isEmpty())
        }
    }
    @Test fun negativeOffsetClamps() {
        val early = seekMarks(song.key, raw, -3000, listOf(star), "a", null)
        assertEquals(setOf(0L), early.stars)
        assertEquals("★ 北风", early.preview(0))
    }
}
