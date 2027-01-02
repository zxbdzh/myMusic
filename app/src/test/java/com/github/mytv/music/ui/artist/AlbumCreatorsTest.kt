package com.github.mytv.music.ui.artist

import com.github.mytv.music.data.ArtistCredit
import com.github.mytv.music.data.Song
import org.junit.Assert.*
import org.junit.Test

class AlbumCreatorsTest {
    private val singer = ArtistCredit("星河", "21")
    private val first = Song(id = "1", name = "浅湾", source = "demo", artistCredits = listOf(singer, singer))
    private val second = first.copy(id = "2", name = "雨天", artistCredits = listOf(singer.copy(id = "22")))

    @Test fun rolesAndTrackOrder() {
        val songs = listOf(first, second, first.copy(id = "3", name = "归途"))
        val raw = "[00:01.00]作曲：星河\n[00:01.00]作词: 星河、星河\n编曲：星河\nProducer: 星河"
        val result = albumCreators(songs, mapOf(first.key to creditLines(raw)))
        assertEquals(2, result.size)
        assertEquals(listOf(0, 2), result[0].works.keys.toList())
        assertEquals(setOf("演唱", "作词", "作曲", "编曲", "制作"), result[0].works[0])
        assertEquals(listOf(1), result[1].works.keys.toList())
        assertEquals(listOf("浅湾", "雨天", "归途"), songs.map { it.title })
    }
    @Test fun ambiguousCreditIsNotAssignedToEitherId() {
        val duet = first.copy(artistCredits = listOf(singer, singer.copy(id = "22")))
        val result = albumCreators(listOf(duet), mapOf(duet.key to creditLines("作曲：星河")))
        assertEquals(3, result.size)
        assertEquals("", result.single { it.works[0] == setOf("作曲") }.id)
    }
    @Test fun noGuessingFromTitleOrUnrelatedLyrics() {
        val track = first.copy(name = "作曲：云", artist = "未知歌手", artistCredits = emptyList())
        assertTrue(albumCreators(listOf(track), mapOf(track.key to creditLines("[00:20]我说作曲：云\n作词：未知\n录音：A"))).isEmpty())
    }
    @Test fun noIdentityDoesNotCrossTracks() {
        val track = first.copy(artistCredits = null, artist = "星河")
        val result = albumCreators(listOf(track, track.copy(id = "b")), emptyMap())
        assertEquals(2, result.size)
        assertTrue(result.all { it.works.size == 1 })
    }
    @Test fun structuredComposerAndRepeatedSignature() {
        val track = first.copy(extra = mapOf("composer" to "月光"))
        val result = albumCreators(listOf(track), mapOf(track.key to creditLines("作曲：月光\n作曲：月光")))
        assertEquals(setOf("作曲"), result.single { it.name == "月光" }.works[0])
    }
    @Test fun identicalIdFromDifferentProvidersStaysSeparate() {
        assertEquals(2, albumCreators(listOf(first, first.copy(source = "other")), emptyMap()).size)
    }
}
