package com.github.mytv.music.playback

import com.github.mytv.music.data.Song
import com.github.mytv.music.ui.LyricsParser
import com.github.mytv.music.ui.offsetBy
import org.junit.Assert.*
import org.junit.Test

class LyricLoopTest {
    private val song = Song(source = "local", id = "sample")
    private val synced = LyricsParser.parse("""[00:01.10]起步
        [00:02.30]伸展
        [00:04.50]转身
        [00:07.00]停下""".trimIndent())
    private val lines = loopLines(song, synced)

    @Test fun alignUndoAndResetKeepLoopOnTheSelectedLine() {
        val initial = checkNotNull(lyricLoop(song.key, lines, 1, 1, 9000))
        var range = initial
        var previous = 0L
        val timing = com.github.mytv.music.ui.player.LyricTiming(previous) { next ->
            range = checkNotNull(range.withOffset(song, synced, previous, next, 9000))
            previous = next
        }
        assertTrue(timing.align(lines[1], 3300L))
        assertEquals(3300L, range.startMs)
        timing.undo()
        assertEquals(initial, range)
        timing.adjust(-500L)
        assertEquals(1800L, range.startMs)
        timing.reset()
        assertEquals(initial, range)
    }

    @Test fun singleLineExcludesNextStart() {
        val loop = checkNotNull(lyricLoop(song.key, lines, 1, 1, 9000))
        assertEquals(LyricLoop(song.key, 1..1, 2300, 4500), loop)
        assertFalse(2299L in loop)
        assertTrue(2300L in loop)
        assertTrue(4499L in loop)
        assertFalse(4500L in loop)
    }

    @Test fun bothEndpointsIncludedInEitherOrder() {
        val expected = LyricLoop(song.key, 0..2, 1100, 7000)
        assertEquals(expected, lyricLoop(song.key, lines, 2, 0, 9000))
        assertEquals(expected, lyricLoop(song.key, lines, 0, 2, 0))
    }

    @Test fun lastLineRequiresUsableDuration() {
        assertEquals(LyricLoop(song.key, 3..3, 7000, 9450), lyricLoop(song.key, lines, 3, 3, 9450))
        assertNull(lyricLoop(song.key, lines, 3, 3, 0))
        assertNull(lyricLoop(song.key, lines, 2, 3, 7000))
        assertEquals(6500L, lyricLoop(song.key, lines, 2, 2, 6500)?.endMs)
    }

    @Test fun respectsAdjustedTimeAndCollapsesZeroLengthLines() {
        val shifted = loopLines(song, synced.offsetBy(-2500))
        assertEquals(listOf(0L, 2000L, 4500L), shifted.map { it.timeMs })
        assertEquals(2000L, lyricLoop(song.key, shifted, 0, 0, 9000)?.endMs)
    }

    @Test fun activeSecondLineFollowsOffsetAndMatchesReopenedSelection() {
        val lyrics = LyricsParser.parse("[00:01]甲\n[00:03]乙\n[00:05]乙\n[00:07]丙")
        val active = LyricLoop(song.key, 1..1, 3000, 5000)
        val shifted = checkNotNull(active.withOffset(song, lyrics, 0, 1000, 13000))
        assertEquals(LyricLoop(song.key, 1..1, 4000, 6000), shifted)
        assertEquals(lyricLoop(song.key, loopLines(song, lyrics.offsetBy(1000)), 1, 1, 13000), shifted)
        assertEquals(active, shifted.withOffset(song, lyrics, 1000, 0, 13000))
        assertNull(shifted.withOffset(song, lyrics, 0, 1000, 13000))
        assertNull(active.withOffset(song, lyrics, 0, -3000, 13000))
    }

    @Test fun rangeKeepsOriginalLinesAcrossZeroMergeAndClipsAtTrackEnd() {
        val active = LyricLoop(song.key, 2..3, 4500, 9000)
        val shifted = checkNotNull(active.withOffset(song, synced, 0, -2500, 9000))
        assertEquals(LyricLoop(song.key, 1..2, 2000, 9000), shifted)
        assertEquals(LyricLoop(song.key, 2..3, 5500, 9000), shifted.withOffset(song, synced, -2500, 1000, 9000))
        assertNull(active.withOffset(song, synced, 0, 2000, 9000))
        val firstThree = LyricLoop(song.key, 0..2, 1100, 7000)
        assertNull(firstThree.withOffset(song, synced, 0, -2500, 9000))
    }

    @Test fun ignoresBooksLiveAndUntimedText() {
        assertTrue(loopLines(song.copy(source = "fanqie"), synced).isEmpty())
        assertTrue(loopLines(song.copy(extra = mapOf("live" to "1")), synced).isEmpty())
        assertTrue(loopLines(song, LyricsParser.parse("没有时间的文字")).isEmpty())
    }

    @Test fun invalidSelectionIsRejected() {
        assertNull(lyricLoop(song.key, lines, -1, 0, 9000))
        assertNull(lyricLoop(song.key, lines, 1, lines.size, 9000))
        assertNull(lyricLoop(song.key, emptyList(), 0, 0, 9000))
    }
}
