package com.mytv.mymusic.ui

import com.mytv.mymusic.data.ai.AiGenre
import org.junit.Assert.assertEquals
import org.junit.Test

class AiClassifyTextTest {
    private val playlist = AiGenre.Jazz.playlistName

    @Test
    fun prefixesResolvedPlatformName() {
        // 网易云来源的歌：提示里要能看出是哪个平台的收藏
        assertEquals(
            "AI 已归入「网易云音乐 · AI 曲风 · 爵士」",
            aiClassifiedText(playlist, source = "netease", platformName = "网易云音乐"),
        )
    }

    @Test
    fun localSongKeepsLocalLabel() {
        assertEquals(
            "AI 已归入「本地 · AI 曲风 · 爵士」",
            aiClassifiedText(playlist, source = "local", platformName = "本地"),
        )
    }

    @Test
    fun unknownSourceFallsBackWithoutPlatform() {
        // 没命中映射时 providerName 会原样返回 id，这种内部 id 不该出现在提示里
        assertEquals("AI 已归入「AI 曲风 · 爵士」", aiClassifiedText(playlist, source = "custom", platformName = "custom"))
        assertEquals("AI 已归入「AI 曲风 · 爵士」", aiClassifiedText(playlist, source = "", platformName = ""))
    }
}
