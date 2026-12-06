package com.github.mytv.music

import com.github.mytv.music.aggregate.AggregationSettings
import com.github.mytv.music.aggregate.PlaybackMode
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置 JSON 的兼容性：删掉「各平台播放方式」和「只用首选平台」以后，旧配置里残留的
 * platformPlayback / pinnedOnly 要被忽略而不是读崩，更不能顺手把同一份 JSON 里的其它设置重置掉。
 */
class AggregationSettingsJsonTest {
    // 和 AppStore 读整份设置用的是同一套宽松配置
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun oldSettingsWithRemovedPlaybackFieldsStillLoad() {
        val saved = """
            {"enabledProviders":["apple-card","qq"],"playbackMode":"Pinned","providerPriority":["qq"],
             "pinnedProvider":"apple-card","pinnedOnly":true,"allowPreview":true,
             "platformPlayback":{"apple":{"mode":"Priority","method":"AppleCard"}}}
        """.trimIndent()

        val settings = json.decodeFromString<AggregationSettings>(saved).withCatalogProviders()

        // 已删除的字段被忽略，同一份 JSON 里的其它设置原样保留
        assertEquals(PlaybackMode.Pinned, settings.playbackMode)
        assertTrue(settings.allowPreview)
        // 旧「Apple Music（卡密）」音源并回 Apple 一个平台，卡密本身仍从 cookie 里读
        assertEquals(listOf("apple", "qq"), settings.enabledProviders)
        assertEquals("apple", settings.pinnedProvider)
    }

    @Test
    fun newSettingsNoLongerWriteRemovedPlaybackFields() {
        val encoded = json.encodeToString(AggregationSettings(playbackMode = PlaybackMode.Priority))
        val keys = json.parseToJsonElement(encoded).jsonObject.keys

        assertFalse("platformPlayback" in keys)
        assertFalse("pinnedOnly" in keys)
    }
}
