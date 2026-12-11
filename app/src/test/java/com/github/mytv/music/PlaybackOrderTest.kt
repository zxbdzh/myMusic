package com.github.mytv.music

import com.github.mytv.music.aggregate.AggregationSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 自动播放候选顺序：pinned（用户显式指定）最前，其余严格按「音乐源」的启用顺序。
 * 来源平台不再插到用户顺序之前——从哪个平台的列表点歌，都按同一份顺序换源。
 */
class PlaybackOrderTest {
    private val settings = AggregationSettings(enabledProviders = listOf("netease", "qq", "kugou", "lx"))

    @Test
    fun enabledOrderIsTheOnlyOrder() {
        // available 里多出来的平台（这里用 bilibili 当冷门平台）不能插到已启用平台之间
        val order = settings.playbackOrder(listOf("qq", "bilibili", "netease", "kugou"), null)
        assertEquals(listOf("netease", "qq", "kugou"), order)
    }

    @Test
    fun disabledOriginIsNotIncluded() {
        // 来源平台没启用时不会被排回来：关掉的平台不参与自动换源
        val order = settings.playbackOrder(listOf("apple", "netease", "qq"), null)
        assertEquals(listOf("netease", "qq"), order)
        assertFalse("apple" in order)
    }

    @Test
    fun pinnedPlatformIsAlwaysFirst() {
        // 手动固定仍然压过用户顺序，哪怕它不在这次可用的平台里（固定平台自己会被放行）
        val order = settings.playbackOrder(listOf("netease", "qq"), "kugou")
        assertEquals(listOf("kugou", "netease", "qq"), order)
    }

    @Test
    fun enabledRelativeOrderIsKept() {
        val order = settings.playbackOrder(listOf("lx", "kugou", "qq", "netease"), null)
        assertEquals(listOf("netease", "qq", "kugou", "lx"), order)
    }

    @Test
    fun disabledPlatformsAreNotBroughtBackByFallback() {
        // providerPriority 是默认顺序表，不能拿它把没启用的平台兜回自动播放
        val order = settings.playbackOrder(listOf("apple"), null)
        assertEquals(emptyList<String>(), order)
    }

    @Test
    fun orderedAttemptsPutTheOriginFirstAndKeepEnabledOrder() {
        val settings = AggregationSettings(enabledProviders = listOf("kuwo", "lx", "soda", "apple"))
        // 来源平台插队，其余按启用顺序；没有对应歌曲的平台也在列表里，由调用方补配
        assertEquals(listOf("soda", "kuwo", "lx", "apple"), settings.orderedAttempts("soda"))
        assertEquals(listOf("kuwo", "lx", "soda", "apple"), settings.orderedAttempts("kuwo"))
        // 来源平台没启用：不参与，启用顺序原样
        assertEquals(listOf("kuwo", "lx", "soda", "apple"), settings.orderedAttempts("netease"))
    }
}
