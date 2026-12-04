package com.mytv.mymusic.data.native

import com.mytv.mymusic.ui.LyricsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** QQ 接口这次只给普通 LRC 时的回退：原文和译文都要保留，不能整份丢掉。 */
class QQPlainLyricTest {
    @Test
    fun plainLrcIsRecognizedAndQrcHexIsNot() {
        assertTrue(looksLikePlainLrc("[00:06.34]你好吗 是我"))
        assertTrue(looksLikePlainLrc("[ti:x]\n[00:01]A"))
        assertFalse(looksLikePlainLrc("5b8899aabbcc"))
        assertFalse(looksLikePlainLrc("[ti:只有标签]"))
        assertFalse(looksLikePlainLrc(""))
    }

    @Test
    fun plainOriginalAndTranslationMergeIntoOneLyric() {
        val merged = mergeLyricLayers(
            original = "[00:01.00]Hello\n[00:03.00]Next",
            translation = "[00:01.00]你好\n[00:03.00]下一句",
        )
        val lines = LyricsParser.parse(merged).lines
        assertEquals(listOf("Hello", "Next"), lines.map { it.text })
        assertEquals(listOf("你好", "下一句"), lines.map { it.translation })
    }
}
