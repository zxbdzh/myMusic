package com.github.mytv.music

import com.github.mytv.music.playback.PlaybackSpeed
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedTest {
    @Test fun listeningKeepsMusicOptionsAndAddsThreeSpeeds() {
        val music = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val extra = listOf(1.75f, 2.5f, 3f)
        assertEquals(music, PlaybackSpeed.options(false))
        assertEquals((music + extra).sorted(), PlaybackSpeed.options(true))
        assertEquals(listOf("1.75×", "2.5×", "3×"), extra.map(PlaybackSpeed::label))
        for (speed in PlaybackSpeed.options(true)) {
            assertEquals(speed, PlaybackSpeed.normalize(speed, listening = true), 0f)
        }
        assertEquals(1f, PlaybackSpeed.normalize(Float.NaN, listening = true), 0f)
        assertEquals(3f, PlaybackSpeed.normalize(4f, listening = true), 0f)
    }

    @Test
    fun normalizeSnapsToNearestOption() {
        assertEquals(1f, PlaybackSpeed.normalize(0.9f), 0f)
        assertEquals(1.25f, PlaybackSpeed.normalize(1.2f), 0f)
        assertEquals(0.5f, PlaybackSpeed.normalize(0f), 0f)
        assertEquals(2f, PlaybackSpeed.normalize(5f), 0f)
        assertEquals(PlaybackSpeed.DEFAULT, PlaybackSpeed.normalize(Float.NaN), 0f)
    }

    @Test
    fun labelUsesShortForm() {
        assertEquals("0.5×", PlaybackSpeed.label(0.5f))
        assertEquals("0.75×", PlaybackSpeed.label(0.75f))
        assertEquals("1×", PlaybackSpeed.label(1f))
        assertEquals("1.25×", PlaybackSpeed.label(1.25f))
        assertEquals("1.5×", PlaybackSpeed.label(1.5f))
        assertEquals("2×", PlaybackSpeed.label(2f))
    }
}
