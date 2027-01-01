package com.github.mytv.music.ui.artist

import com.github.mytv.music.data.AlbumSummary
import com.github.mytv.music.data.Song
import com.github.mytv.music.ui.CollectionUiState
import com.github.mytv.music.ui.poster.collectionWallMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumShareCardTest {
    @Test fun onlyAlbumLinkSurvivesSparseDetail() {
        val link = "https://music.example.org/album/9?a=1&b=2#disc"
        val seed = AlbumSummary("9", "夜", "test", link = link)
        val detail = seed.copy(link = "")
        assertTrue(seed.hasHeaderInfo())
        assertTrue(detail.copy(artist = "北岸").hasHeaderInfo())
        assertEquals(link, albumShareLink(mergeAlbumHeader(seed, detail).link))
        assertEquals(link, albumShareLink(mergeAlbumHeader(detail, seed).link))
    }

    @Test fun missingOrPrivateLinkHasNoCode() {
        for (link in listOf("", "  ", "content://cover/1", "https://", "http://me:secret@example.org/album", "file:///a")) {
            assertNull(albumShareLink(link))
        }
    }

    @Test fun detailOnlyOverridesAWebLinkWithAnotherWebLink() {
        val seed = AlbumSummary("9", "夜", "test", link = "https://music.example.org/album/9")
        assertEquals(seed.link, mergeAlbumHeader(seed, seed.copy(link = "music://album/9")).link)
        val updated = seed.copy(link = "https://music.example.org/#/album?id=9")
        assertEquals(updated.link, mergeAlbumHeader(seed, updated).link)
    }

    @Test fun artistFallsBackToThePageWithoutUsingTrackCounts() {
        val page = CollectionUiState(subtitle = "海风 / 北岸 / 3 首", songs = listOf(Song()))
        assertEquals("海风 / 北岸", page.albumShareArtist())
        assertEquals("未知歌手", page.copy(subtitle = "专辑 / 3 首").albumShareArtist())
        assertEquals("未知歌手", page.copy(subtitle = "3 首").albumShareArtist())
        assertEquals("原唱", page.copy(songs = listOf(Song(artist = "原唱"))).albumShareArtist())
    }

    @Test fun singleAndExactBoundaryNeverProduceAnEmptyPage() {
        assertEquals(emptyList<IntRange>(), albumPageRanges(emptyList(), 80))
        assertEquals(listOf(0..0), albumPageRanges(listOf(80), 80))
        assertEquals(listOf(0..1, 2..2), albumPageRanges(listOf(40, 40, 100), 80))
    }

    @Test fun longListKeepsDuplicatesAndOrderAcrossPageBreaks() {
        val songs = List(217) { Song(id = "${it % 7}", name = if (it % 5 == 0) "长标题".repeat(20) else "歌 $it") }
        val heights = songs.map { if (it.name.length > 12) 210 else 80 }
        val pages = albumPageRanges(heights, 915)
        assertTrue(pages.size > 10)
        assertTrue(pages.all { page -> page.sumOf { heights[it] } <= 915 })
        assertEquals(songs.indices.toList(), pages.flatten())
        assertEquals(songs, pages.flatMap { page -> page.map { songs[it] } })
    }

    @Test fun tvPosterOpensAlbumPreviewOnlyWhenSupplied() {
        var opened = false
        val menu = collectionWallMenu("专辑", "海", "播放全部", true, null, false, null,
            shareAlbum = { opened = true }, onPlayAll = {}, onShuffle = {}, onLocate = {}, onList = {}, onSettings = {})
        assertFalse(opened)
        menu.items.single { it.label == "专辑分享图" }.onClick()
        assertTrue(opened)
    }
}
