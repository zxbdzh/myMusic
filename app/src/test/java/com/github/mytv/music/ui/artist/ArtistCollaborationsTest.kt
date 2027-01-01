package com.github.mytv.music.ui.artist

import com.github.mytv.music.data.ArtistCredit
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.native.AppleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistCollaborationsTest {
    private val page = ArtistUiState("test|a", "test", id = "a", name = "甲")
    private val self = ArtistCredit("甲", "a")
    private val guest = ArtistCredit("乙", "b")
    private val song = Song(id = "1", source = "test", name = "示例", artist = "甲、乙")

    @Test
    fun `extra guest without an id survives a duplicate with the same identified guest`() {
        val library = song.copy(artistCredits = listOf(self, guest))
        val noId = ArtistCredit("丙")
        val hot = song.copy(artist = "甲、乙、丙", artistCredits = listOf(self, guest, noId))
        val people = page.copy(songs = listOf(library), hotSongs = listOf(hot)).collaborations().people
        assertEquals(listOf(guest, noId), people.map { it.credit })
        assertTrue(people.last().credit.id.isBlank())
        assertEquals(listOf(song.key, song.key), people.map { it.songs.single().key })
    }

    @Test
    fun `complementary identified guests count once in either response order`() {
        val other = ArtistCredit("丁", "d")
        val one = song.copy(artistCredits = listOf(self, guest))
        val two = song.copy(artist = "甲、丁", artistCredits = listOf(self, other))
        val results = listOf(one to two, two to one).map { (library, hot) ->
            page.copy(songs = listOf(library), hotSongs = listOf(hot)).collaborations().people
                .map { it.credit to it.songs.single().key }
        }
        val expected = listOf(guest to song.key, other to song.key)
        assertEquals(listOf(expected, expected.reversed()), results)
    }

    @Test
    fun `later credits fill earlier queue positions without admitting a conflicting self id`() {
        val first = song.copy(artistCredits = listOf(self))
        val second = song.copy(id = "2", artistCredits = listOf(self, guest))
        val filled = song.copy(artistCredits = listOf(self, guest))
        val conflict = song.copy(artistCredits = listOf(self.copy(id = "other"), ArtistCredit("丁", "d")))
        val people = page.copy(songs = listOf(first, second), hotSongs = listOf(conflict, filled, filled))
            .collaborations().people
        assertEquals(guest, people.single().credit)
        assertEquals(listOf(filled, second), people.single().songs)
    }

    @Test
    fun `structured band suppresses text fragments but keeps an additional text guest`() {
        val band = ArtistCredit("乙、丙", "band")
        val structured = song.copy(artistCredits = listOf(self, band))
        val text = song.copy(artist = "甲、乙、丙、丁")
        for ((library, hot) in listOf(structured to text, text to structured)) {
            val people = page.copy(songs = listOf(library), hotSongs = listOf(hot)).collaborations().people
            assertEquals(2, people.size)
            assertEquals(mapOf(band to structured, ArtistCredit("丁") to text), people.associate { it.credit to it.songs.single() })
        }
    }

    @Test
    fun `counts each work once across both responses and keeps the original queue`() {
        val one = song.copy(artistCredits = listOf(self, guest, guest, ArtistCredit("丙", "c")))
        val two = song.copy(id = "2", artistCredits = listOf(guest.copy(name = "别名"), self))
        val result = page.copy(songs = listOf(one, one, two), hotSongs = listOf(one, two)).collaborations()
        assertEquals(listOf("b", "c"), result.people.map { it.credit.id })
        assertEquals(listOf(one, two), result.people.first().songs)
        assertEquals(listOf(one), result.people.last().songs)
    }

    @Test
    fun `same names with different or missing ids stay separate`() {
        val one = song.copy(artistCredits = listOf(self, guest, guest.copy(id = "c"), self.copy(id = "d")))
        val two = song.copy(id = "2", artist = "甲 feat. 乙")
        val three = song.copy(id = "3", artistCredits = listOf(self, guest.copy(id = "0")))
        val people = page.copy(songs = listOf(one, two, three)).collaborations().people
        assertEquals(listOf("b", "c", "d", "", ""), people.map { it.credit.id })
        assertEquals(5, people.distinctBy { it.key }.size)
        assertTrue(people.all { it.songs.size == 1 })
    }

    @Test
    fun `skips foreign sources incomplete identity conflicting ids and inferred text`() {
        val rows = listOf(
            song.copy(source = "other"), song.copy(id = ""), song.copy(artist = "甲乙、乙"),
            song.copy(artist = "", name = "甲 feat. 乙"), song.copy(artistCredits = emptyList()),
            song.copy(artistCredits = listOf(self.copy(id = "other"), guest)),
        )
        val result = page.copy(songs = rows).collaborations()
        assertFalse(result.hasCredits)
        assertTrue(result.people.isEmpty())
    }

    @Test
    fun `solo and placeholders differ from missing credits`() {
        val result = page.copy(hotSongs = listOf(song.copy(artist = "甲、甲、群星、未知歌手"))).collaborations()
        assertTrue(result.hasCredits)
        assertTrue(result.people.isEmpty())
        assertFalse(page.copy(songs = listOf(song.copy(artist = ""))).collaborations().hasCredits)
    }

    @Test
    fun `structured names stay intact and supersede a text duplicate`() {
        val group = ArtistCredit("乙、丙", "g")
        val rich = song.copy(artistCredits = listOf(self, group))
        val result = page.copy(songs = listOf(song), hotSongs = listOf(rich)).collaborations()
        assertEquals(group, result.people.single().credit)
        assertEquals(rich, result.people.single().songs.single())
    }

    @Test
    fun `solo duplicate with self id does not erase a shared work`() {
        val solo = song.copy(artistCredits = listOf(self))
        for (rows in listOf(listOf(song, solo), listOf(solo, song))) {
            val result = page.copy(songs = rows).collaborations().people.single()
            assertEquals(ArtistCredit("乙"), result.credit)
            assertEquals(listOf(song), result.songs)
        }
    }

    @Test
    fun `apple artist relationships retain paired ids without splitting a band`() {
        val rows = AppleProvider().parseArtistSongs("""
            {"data":[{"id":"1","attributes":{"artistName":"甲 & 乙、丙"},
             "relationships":{"artists":{"data":[{"id":"a","attributes":{"name":"甲"}},
             {"id":"g","attributes":{"name":"乙、丙"}}]}}}]}
        """)
        assertEquals(ArtistCredit("乙、丙", "g"), page.copy(source = "apple", songs = rows).collaborations().people.single().credit)
    }
}
