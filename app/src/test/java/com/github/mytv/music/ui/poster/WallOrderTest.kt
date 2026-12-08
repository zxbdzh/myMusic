package com.github.mytv.music.ui.poster

import com.github.mytv.music.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WallOrderTest {
    private fun song(id: String, name: String, artist: String, duration: Int, source: String = "netease") =
        Song(id = id, name = name, artist = artist, duration = duration, source = source)

    private val sunny = song("1", "晴天", "周杰伦", 269)
    private val sunnyOtherSource = song("m1", "晴天", "周杰伦", 270, source = "kugou")
    private val sunnyLive = song("2", "晴天 (Live)", "周杰伦", 269)
    private val sunnyLonger = song("3", "晴天", "周杰伦", 276)
    private val otherArtist = song("4", "晴天", "张三", 269)
    private val another = song("5", "七里香", "周杰伦", 299)

    @Test
    fun offKeepsTheQueueAsIs() {
        val songs = listOf(sunny, sunnyOtherSource, another)
        assertEquals(listOf(0, 1, 2), wallOrder(songs, hideDuplicates = false))
    }

    @Test
    fun emptyQueueIsEmpty() {
        assertEquals(emptyList<Int>(), wallOrder(emptyList(), hideDuplicates = true))
    }

    @Test
    fun sameRecordingCollapsesToItsFirstCopy() {
        val songs = listOf(sunny, sunnyOtherSource, another)
        // 同源不同 id 和跨源同名同歌手同时长都算同一首重录，只留第一张
        assertEquals(listOf(0, 2), wallOrder(songs, hideDuplicates = true))
    }

    @Test
    fun differentVersionsOrDurationsStay() {
        val songs = listOf(sunny, sunnyLive, sunnyLonger, otherArtist, another)
        // Live 版、时长差 7 秒、歌手不同：都不是同一段录音，一张都不藏
        assertEquals(listOf(0, 1, 2, 3, 4), wallOrder(songs, hideDuplicates = true))
    }

    @Test
    fun thePlayingSongAlwaysStaysOnTheWall() {
        val songs = listOf(sunny, sunnyOtherSource, another)
        // 正在播放的是被判重复的第二首：镜头要跟得到它，所以两首都留
        assertEquals(listOf(0, 1, 2), wallOrder(songs, hideDuplicates = true, playing = 1))
    }

    @Test
    fun orderIsAlwaysRealQueueIndicesInQueueOrder() {
        val songs = listOf(sunny, another, sunnyOtherSource)
        val order = wallOrder(songs, hideDuplicates = true)
        assertEquals(listOf(0, 1), order)
        assertTrue(order.all { it in songs.indices })
        assertEquals(order.sorted(), order)
    }

    @Test
    fun loopingMapsPositionsThroughTheOrder() {
        val order = wallOrder(listOf(sunny, sunnyOtherSource, another), hideDuplicates = true)
        val field = fieldFor(order.size, order)
        // 序列第 0 位是队列第 1 首，第 1 位是队列第 3 首
        assertEquals(0, field.songAt(0, 0, 0))
        assertEquals(2, field.songAt(0, 0, 1))
        // 序列用完之后多出来的位空着，不再回到序列开头
        assertEquals(-1, field.songOf(2))
    }

    @Test
    fun feedBandSongAtReturnsQueueIndexAndGhostsStaySynthetic() {
        val order = wallOrder(listOf(sunny, sunnyOtherSource, another), hideDuplicates = true)
        val field = WallField.FeedBand(rows = 1, songs = order.size, order = order)
        assertEquals(0, field.songAt(0, 0, 0))
        assertEquals(2, field.songAt(0, 0, 1))
        // 序列后面接的是占位格：合成下标，不会被当成一首歌
        val ghost = field.songAt(0, 0, 2)
        assertTrue(isGhostSlot(ghost))
        assertFalse(field.isGhost(2))
        assertEquals(1f, field.ghostAlpha(ghost), 1e-6f)
    }

    @Test
    fun posOfSongFindsTheCompressedPosition() {
        val order = wallOrder(listOf(sunny, sunnyOtherSource, another), hideDuplicates = true)
        val field = WallField.FeedBand(rows = 1, songs = order.size, order = order)
        assertEquals(SlotPos(0, 0, 0), field.posOfSong(0))
        assertEquals(SlotPos(0, 0, 1), field.posOfSong(2))
        // 被藏起来的那首不在墙上，也就没有位置
        assertNull(field.posOfSong(1))
    }

    @Test
    fun hidingOnlyChangesTheWallNotTheSongList() {
        val songs = listOf(sunny, sunnyOtherSource, another)
        wallOrder(songs, hideDuplicates = true)
        // 序列只是一份下标表，原来的队列一点没动
        assertEquals(listOf(0, 1, 2), songs.indices.toList())
        assertEquals("m1", songs[1].id)
    }
}
