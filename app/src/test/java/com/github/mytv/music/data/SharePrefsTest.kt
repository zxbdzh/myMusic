package com.github.mytv.music.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharePrefsTest {

    @Test
    fun `nothing stored reads the draft defaults`() {
        val prefs = SharePrefsCodec.read(mutablePreferencesOf())
        assertEquals(SharePrefs(), prefs)
        assertEquals(ShareCardStyle.Rushed, prefs.style)
        assertEquals(ShareCardPalette.Vibrant, prefs.palette)
        assertEquals(ShareCardCorners.Rounded, prefs.corners)
        assertEquals(ShareCardShape.Cookie12, prefs.shape)
        assertEquals(ShareCardAspect.Portrait, prefs.aspect)
        assertEquals(false, prefs.fullScreen)
        assertEquals(false, prefs.translation)
        assertEquals(ShareTextFormat.WithSong, prefs.textFormat)
        assertEquals(0xFFD8F05A.toInt(), prefs.customBackground)
        assertEquals(0xFF14140F.toInt(), prefs.customContent)
        // 没配过分享服务：地址是空串，不是某个默认实例
        assertEquals("", prefs.serverUrl)
    }

    @Test
    fun `share service address round-trips`() {
        val prefs = SharePrefs(serverUrl = "https://share.example.com")
        val values = mutablePreferencesOf()
        SharePrefsCodec.write(values, prefs)
        assertEquals("https://share.example.com", SharePrefsCodec.read(values).serverUrl)
    }

    @Test
    fun `written prefs read back the same`() {
        val prefs = SharePrefs(
            style = ShareCardStyle.Messy,
            palette = ShareCardPalette.Custom,
            corners = ShareCardCorners.Square,
            shape = ShareCardShape.Rectangle,
            fullScreen = true,
            translation = true,
            textFormat = ShareTextFormat.WithLink,
            customBackground = 0xFF102030.toInt(),
            customContent = 0xFFFFFFFF.toInt(),
        )
        val values = mutablePreferencesOf()
        SharePrefsCodec.write(values, prefs)
        assertEquals(prefs, SharePrefsCodec.read(values))
    }

    @Test
    fun `unknown enum names fall back without touching other fields`() {
        val values = mutablePreferencesOf()
        SharePrefsCodec.write(values, SharePrefs(style = ShareCardStyle.Brat, fullScreen = true, corners = ShareCardCorners.Square))
        values[SharePrefsCodec.style] = "Bogus"
        values[SharePrefsCodec.palette] = "Bogus"
        values[SharePrefsCodec.shape] = "Bogus"
        values[SharePrefsCodec.aspect] = "Bogus"
        values[SharePrefsCodec.textFormat] = "Bogus"
        val prefs = SharePrefsCodec.read(values)
        assertEquals(ShareCardStyle.Rushed, prefs.style)
        assertEquals(ShareCardPalette.Vibrant, prefs.palette)
        assertEquals(ShareCardShape.Cookie12, prefs.shape)
        assertEquals(ShareCardAspect.Portrait, prefs.aspect)
        assertEquals(ShareTextFormat.WithSong, prefs.textFormat)
        assertEquals(ShareCardCorners.Square, prefs.corners)
        assertEquals(true, prefs.fullScreen)
    }

    @Test
    fun `key names stay fixed`() {
        assertEquals(
            listOf(
                "share_style", "share_palette", "share_corners", "share_shape", "share_full",
                "share_translation", "share_text_format", "share_custom_bg", "share_custom_fg",
                "share_server_url", "share_aspect",
            ),
            listOf(
                SharePrefsCodec.style, SharePrefsCodec.palette, SharePrefsCodec.corners, SharePrefsCodec.shape,
                SharePrefsCodec.fullScreen, SharePrefsCodec.translation, SharePrefsCodec.textFormat,
                SharePrefsCodec.customBackground, SharePrefsCodec.customContent, SharePrefsCodec.serverUrl,
                SharePrefsCodec.aspect,
            ).map { it.name },
        )
    }

    @Test
    fun `style line counts follow the draft`() {
        assertEquals(2, ShareCardStyle.Couplet.lines)
        assertEquals(0, ShareCardStyle.AlbumArt.lines)
        listOf(ShareCardStyle.Quote, ShareCardStyle.Messy, ShareCardStyle.Brat).forEach { assertEquals(1, it.lines) }
        listOf(ShareCardStyle.Spotify, ShareCardStyle.Rushed, ShareCardStyle.Vertical, ShareCardStyle.Hypnotic, ShareCardStyle.Player)
            .forEach { assertEquals(null, it.lines) }
        // 参考 oh my go 的五款：固定画幅，放得下三句
        ShareCardStyle.entries.filter { it.mygo }.forEach {
            assertEquals(3, it.lines)
            assertTrue(it.mygo)
        }
        assertEquals(5, ShareCardStyle.entries.count { it.mygo })
        assertEquals(15, ShareCardStyle.entries.size)
        assertEquals(21, ShareCardShape.entries.size)
        assertEquals(2, ShareCardAspect.entries.size)
    }
}
