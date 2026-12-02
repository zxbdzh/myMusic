package com.mytv.mymusic.overlay

import android.view.WindowManager.LayoutParams
import com.mytv.mymusic.data.FloatingLyricsDisplay
import com.mytv.mymusic.data.FloatingLyricsStyle
import com.mytv.mymusic.data.Song
import kotlinx.serialization.json.Json
import com.mytv.mymusic.widget.PlaybackSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingLyricsRulesTest {
    @Test
    fun lockChangesTouchabilityAndUsesTheSystemLimitOnlyWhenLocked() {
        val unlocked = floatingLyricsWindowFlags(false)
        assertEquals(0, unlocked and LayoutParams.FLAG_NOT_TOUCHABLE)
        assertEquals(unlocked or LayoutParams.FLAG_NOT_TOUCHABLE, floatingLyricsWindowFlags(true))
        assertEquals(0.72f, floatingLyricsWindowAlpha(true, 0.72f), 0f)
        assertEquals(1f, floatingLyricsWindowAlpha(false, 0.72f), 0f)
        assertEquals(1f, floatingLyricsWindowAlpha(true, null), 0f)
    }

    private fun snapshot(
        lyrics: String = "",
        lyricsReady: Boolean = true,
        positionMs: Long = 1_500,
        playing: Boolean = false,
    ) = PlaybackSnapshot(
        song = Song(id = "1", name = "Song", artist = "Artist", source = "netease"),
        index = 0,
        queueSize = 1,
        playing = playing,
        live = true,
        positionMs = positionMs,
        anchorAt = 100,
        durationMs = 10_000,
        lyrics = lyrics,
        lyricsReady = lyricsReady,
    )

    @Test
    fun currentLinePrefersItsTranslation() {
        val content = floatingLyricsContent(
            snapshot("[00:01.00]Hello\n[00:01.00]你好\n[00:03.00]Next"),
            now = 100,
            display = FloatingLyricsDisplay.Translation,
        )
        assertEquals("Hello", content.primary)
        assertEquals("你好", content.secondary)
        assertTrue(content.canControl)
        assertFalse(content.playing)
    }

    @Test
    fun nextLineOnlyAppearsInNextMode() {
        val track = snapshot("[00:01.00]Hello\n[00:03.00]Next")
        assertEquals("Hello", floatingLyricsContent(track, 100).primary)
        assertEquals("", floatingLyricsContent(track, 100).secondary)
        assertEquals("", floatingLyricsContent(track, 100, FloatingLyricsDisplay.Translation).secondary)
        assertEquals("Next", floatingLyricsContent(track, 100, FloatingLyricsDisplay.Next).secondary)
        assertEquals("", floatingLyricsContent(track.copy(positionMs = 3_100), 100, FloatingLyricsDisplay.Next).secondary)
    }

    @Test
    fun legacyStyleRetainsColorsAndFontAndUsesNewDefaults() {
        val style = Json.decodeFromString<FloatingLyricsStyle>("""{"textColor":123,"secondaryColor":456,"fontScale":1.4}""")
        assertEquals(123, style.textColor)
        assertEquals(456, style.secondaryColor)
        assertEquals(1.4f, style.fontScale, 0f)
        assertEquals(FloatingLyricsDisplay.Current, style.display)
        assertFalse(style.locked)
    }

    @Test
    fun positionMigrationPicksThePreviousWidthAndLayoutKeepsRoomForControls() {
        assertTrue(legacyFloatingLyricsOrientation(972, 1920, 1080))
        assertFalse(legacyFloatingLyricsOrientation(1728, 1080, 1920))
        assertEquals(750, floatingLyricsWidth(1000, 75, 152))
        assertEquals(152, floatingLyricsWidth(270, 50, 152))
        assertEquals(120, floatingLyricsWidth(120, 50, 152))
    }

    @Test
    fun noPlaybackAndNoLyricsHaveDistinctPlaceholders() {
        val empty = floatingLyricsContent(null, now = 100)
        assertEquals("myMusic 悬浮歌词", empty.primary)
        assertFalse(empty.canControl)

        val noLyrics = floatingLyricsContent(snapshot(), now = 100)
        assertEquals("Song", noLyrics.primary)
        assertEquals("暂时没有歌词", noLyrics.secondary)

        val loading = floatingLyricsContent(snapshot(lyricsReady = false, playing = true), now = 100)
        assertEquals("正在取歌词…", loading.secondary)
        assertTrue(loading.playing)
    }

    @Test
    fun televisionCannotStartDesktopLyricsEvenFromAnOldEnabledConfiguration() {
        assertFalse(floatingLyricsServiceAllowed(television = true, enabled = true, hasPermission = true))
        assertFalse(floatingLyricsServiceAllowed(television = true, enabled = false, hasPermission = true))
    }

    @Test
    fun phonesNeedBothTheSwitchAndOverlayPermission() {
        assertTrue(floatingLyricsServiceAllowed(television = false, enabled = true, hasPermission = true))
        assertFalse(floatingLyricsServiceAllowed(television = false, enabled = true, hasPermission = false))
        assertFalse(floatingLyricsServiceAllowed(television = false, enabled = false, hasPermission = true))
    }

    @Test
    fun permissionLossStopsServiceAndClearsAttachedStateAndSavedSwitch() = runTest {
        val attached = MutableStateFlow(true)
        var enabled = true
        val stopped = stopFloatingLyricsForRevokedPermission(
            hasPermission = false,
            overlayAttached = attached,
            saveEnabled = { enabled = it },
        )

        assertTrue(stopped)
        assertFalse(attached.value)
        assertFalse(enabled)
    }

    @Test
    fun draggingIsClampedToEveryVisibleEdge() {
        assertEquals(
            FloatingLyricsPosition(0, 0),
            clampFloatingLyricsPosition(-20, -30, 200, 60, 1080, 1920),
        )
        assertEquals(
            FloatingLyricsPosition(880, 1860),
            clampFloatingLyricsPosition(2000, 3000, 200, 60, 1080, 1920),
        )
        assertEquals(
            FloatingLyricsPosition(100, 200),
            clampFloatingLyricsPosition(100, 200, 200, 60, 1080, 1920),
        )
    }

    @Test
    fun anOverlayLargerThanTheScreenStillGetsAUsableOrigin() {
        assertEquals(
            FloatingLyricsPosition(0, 0),
            clampFloatingLyricsPosition(500, 500, 1200, 2000, 1080, 1920),
        )
    }

    @Test
    fun fontScaleIsClampedToTheRangeTheSettingsSliderUses() {
        assertEquals(0.7f, clampFloatingLyricsFontScale(0.1f), 0.001f)
        assertEquals(1f, clampFloatingLyricsFontScale(1f), 0.001f)
        assertEquals(1.8f, clampFloatingLyricsFontScale(9f), 0.001f)
        // 夹紧后的值落在滑块范围里：设置页显示的字号和悬浮窗画出来的字号永远一致
        assertTrue(clampFloatingLyricsFontScale(1.35f) in FLOATING_LYRICS_FONT_SCALE_RANGE)
    }

    @Test
    fun bothLinesScaleTogetherAndKeepTheirRatio() {
        assertEquals(20f, floatingLyricsPrimaryTextSize(1f), 0.001f)
        assertEquals(13f, floatingLyricsSecondaryTextSize(1f), 0.001f)
        assertEquals(28f, floatingLyricsPrimaryTextSize(1.4f), 0.001f)
        assertEquals(18.2f, floatingLyricsSecondaryTextSize(1.4f), 0.001f)
    }
}
