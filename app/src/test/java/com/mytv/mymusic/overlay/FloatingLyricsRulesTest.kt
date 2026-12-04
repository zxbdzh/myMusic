package com.mytv.mymusic.overlay

import android.view.WindowManager.LayoutParams
import com.mytv.mymusic.data.FloatingLyricsDisplay
import com.mytv.mymusic.data.FloatingLyricsStyle
import com.mytv.mymusic.data.Song
import com.mytv.mymusic.data.migrateFloatingLyricsStyle
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import com.mytv.mymusic.widget.PlaybackSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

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
        assertFalse(style.sublineSwitches)
        assertFalse(style.showTranslation)
        assertEquals(1, style.primaryMaxLines)
        assertEquals(100, style.textAlpha)
        assertTrue(style.fadeAnimation)
        // 旧配置和新安装默认固定色，不会被悄悄切换成跟随封面
        assertFalse(style.followCoverColor)
    }

    @Test
    fun legacyDisplayMigratesToIndependentSwitchesOnce() {
        val translation = migrateFloatingLyricsStyle(FloatingLyricsStyle(display = FloatingLyricsDisplay.Translation))
        assertTrue(translation.sublineSwitches)
        assertTrue(translation.showTranslation)
        assertFalse(translation.showNextLine)

        val next = migrateFloatingLyricsStyle(FloatingLyricsStyle(display = FloatingLyricsDisplay.Next))
        assertTrue(next.showNextLine)
        assertFalse(next.showTranslation)

        // 已经写过新版开关后，不再让旧的 display 覆盖用户的选择。
        val explicit = migrateFloatingLyricsStyle(
            FloatingLyricsStyle(display = FloatingLyricsDisplay.Next, sublineSwitches = true, showTranslation = true),
        )
        assertTrue(explicit.showTranslation)
        assertFalse(explicit.showNextLine)
    }

    @Test
    fun newStyleFieldsSurviveJsonRoundTrip() {
        val style = FloatingLyricsStyle(
            showTranslation = true,
            showRomanization = true,
            showNextLine = true,
            sublineSwitches = true,
            primaryMaxLines = 2,
            textAlpha = 35,
            fadeAnimation = false,
            followCoverColor = true,
        )
        assertEquals(style, Json.decodeFromString<FloatingLyricsStyle>(Json.encodeToString(style)))
    }

    @Test
    fun sublinesFollowIndependentSwitchesAndKeepAtMostTwo() {
        val track = snapshot("[00:01.00]Hello\n[00:01.00]ni hao\n[00:01.00]哈喽\n[00:03.00]Next")
        val all = floatingLyricsContent(
            track, 100,
            showTranslation = true, showRomanization = true, showNextLine = true,
        )
        // 翻译 > 音译 > 下一句，超过两条时下一句让位。
        assertEquals(listOf("哈喽", "ni hao"), all.secondaries)
        assertEquals(3_000L, all.lineEndMs)

        val withoutTranslation = floatingLyricsContent(
            track, 100,
            showTranslation = false, showRomanization = true, showNextLine = true,
        )
        assertEquals(listOf("ni hao", "Next"), withoutTranslation.secondaries)

        // 不传新开关时仍按旧枚举工作。
        assertEquals(listOf("Next"), floatingLyricsContent(track, 100, FloatingLyricsDisplay.Next).secondaries)
        assertEquals(listOf("哈喽"), floatingLyricsContent(track, 100, FloatingLyricsDisplay.Translation).secondaries)
    }

    @Test
    fun lastLineEndsAtTrackDuration() {
        assertEquals(10_000L, floatingLyricsContent(snapshot("[00:01.00]Hello"), 100).lineEndMs)
    }

    @Test
    fun textAlphaOnlyScalesTheTextColorAndValuesAreClamped() {
        assertEquals(0x7FFFFFFF, floatingLyricsTextColor(0xFFFFFFFF.toInt(), 50))
        assertEquals(0x80FFFFFF.toInt(), floatingLyricsTextColor(0x80FFFFFF.toInt(), 100))
        assertEquals(10, clampFloatingLyricsTextAlpha(0))
        assertEquals(100, clampFloatingLyricsTextAlpha(999))
        assertEquals(1, clampFloatingLyricsPrimaryMaxLines(0))
        assertEquals(2, clampFloatingLyricsPrimaryMaxLines(9))
    }

    @Test
    fun coverSeedIsOnlyUsedWhenItBelongsToTheCurrentCover() {
        assertEquals(0x112233, floatingLyricsCoverSeed(true, 0x112233, "cover-a", "cover-a"))
        // 没开跟随、取色失败、无封面、或是上一首晚到的结果，都回退固定色
        assertNull(floatingLyricsCoverSeed(false, 0x112233, "cover-a", "cover-a"))
        assertNull(floatingLyricsCoverSeed(true, 0, "cover-a", "cover-a"))
        assertNull(floatingLyricsCoverSeed(true, 0x112233, "", ""))
        assertNull(floatingLyricsCoverSeed(true, 0x112233, "cover-a", "cover-b"))
    }

    @Test
    fun coverTextColorKeepsBrightSeedsAndLiftsDarkOnes() {
        assertEquals(0xFFFFFFFF.toInt(), floatingLyricsCoverTextColor(0xFFFFFFFF.toInt()))
        assertEquals(0xFF00FF00.toInt(), floatingLyricsCoverTextColor(0xFF00FF00.toInt()))
        // 透明封面种子也输出不透明色，透明度仍由 textAlpha 单独控制
        assertEquals(0xFF, floatingLyricsCoverTextColor(0x3300FF00) ushr 24)

        // 黑白或很暗的封面会被抬到最低可读亮度，而不是直接变成看不清的近黑色
        assertTrue(relativeLuminance(floatingLyricsCoverTextColor(0x000000)) >= 0.34)
        assertTrue(relativeLuminance(floatingLyricsCoverTextColor(0xFF000080.toInt())) >= 0.34)
    }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(shift: Int): Double {
            val v = ((argb shr shift) and 0xFF) / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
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
