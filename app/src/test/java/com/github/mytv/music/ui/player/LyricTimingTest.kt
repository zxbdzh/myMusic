package com.github.mytv.music.ui.player

import com.github.mytv.music.ui.LyricsParser
import com.github.mytv.music.ui.offsetBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricTimingTest {
    private val lyrics = LyricsParser.parse("[00:01.00]测试开头\n[00:10.00]<00:10.00>测试</00:10.50>句子")
    private val line = lyrics.lines.last()
    private val saved = mutableListOf<Long>()
    private val timing = LyricTiming(0L) { saved += it }

    @Test fun delayedOnceEvenWhenPausedAndSelectedTwice() {
        repeat(2) { assertTrue(timing.align(line, 12_300)) }
        assertEquals(listOf(2300L), saved)
        assertEquals("延后 2.3 秒", lyricOffsetLabel(timing.offsetMs))
        val shifted = lyrics.offsetBy(timing.offsetMs)
        assertEquals(12_300L, shifted.lines.last().timeMs)
        assertEquals(12_300L, shifted.lines.last().words.first().startMs)
        assertEquals(10_000L, line.timeMs)
        assertEquals(line, timing.alignedLine)
        timing.undo()
        assertEquals(0L, timing.offsetMs)
        assertNull(timing.alignedLine)
        assertNull(timing.previousMs)
    }

    @Test fun advanceAndRealignAfterClippingAtZero() {
        timing.align(line, 7_625)
        assertEquals("提前 2.375 秒", lyricOffsetLabel(timing.offsetMs))
        assertEquals(0L, lyrics.offsetBy(timing.offsetMs).lines.first().timeMs)
        timing.align(lyrics.lines.first(), 300)
        assertEquals(-700L, timing.offsetMs)
        timing.undo()
        assertEquals(-2375L, timing.offsetMs)
    }

    @Test fun manualAdjustmentResetAndUndoRestoreTheLastValue() {
        timing.adjust(-1000)
        timing.adjust(500)
        timing.align(line, 12_300)
        timing.undo()
        timing.undo()
        timing.adjust(100)
        timing.reset()
        timing.undo()
        assertEquals(listOf(-1000L, -500L, 2300L, -500L, -400L, 0L, -400L), saved)
    }

    @Test fun restoredOffsetIsReplacedAndUndoDoesNotCrossRecordings() {
        val restored = LyricTiming(412L) { saved += it }
        restored.align(line, 12_300)
        val reopened = LyricTiming(saved.last()) { saved += it }
        reopened.align(line, 12_300)
        reopened.undo()
        assertEquals(listOf(2300L), saved)
        assertEquals(0L, timing.offsetMs)
        assertNull(timing.previousMs)
    }

    @Test fun outOfRangeDoesNotClaimSuccessOrReplaceUndo() {
        timing.align(line, 40_000)
        timing.adjust(100)
        assertFalse(timing.align(line, 40_001))
        timing.undo()
        assertEquals(listOf(30_000L, 0L), saved)
    }
}
