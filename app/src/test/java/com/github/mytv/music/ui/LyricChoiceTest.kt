package com.github.mytv.music.ui

import androidx.room.Room
import com.github.mytv.music.data.AppDatabase
import com.github.mytv.music.data.LyricTextPrefs
import com.github.mytv.music.data.Playlist
import com.github.mytv.music.data.ProviderInfo
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.local.LocalLrc
import com.github.mytv.music.data.native.NativeProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = android.app.Application::class)
class LyricChoiceTest {
    private val studio = Song("1", "纸风车", "测试乐队", "录音室", source = "demo")
    private val live = studio.copy(id = "2", album = "现场")
    private val choice = LyricChoice("demo:3", "测试版本", "[00:01]测试句")
    private val provider = object : NativeProvider {
        override val info = ProviderInfo("demo", "测试库")
        override suspend fun searchSongs(cookie: String, keyword: String) =
            listOf(studio, live, live).filter { it.name == keyword }
        override suspend fun searchArtists(cookie: String, keyword: String) = listOf(Playlist("artist", keyword))
        override suspend fun searchAlbums(cookie: String, keyword: String) = listOf(Playlist("album", keyword))
        override suspend fun artistSongs(cookie: String, id: String) = listOf(studio, live).also { assertEquals("artist", id) }
        override suspend fun albumSongs(cookie: String, id: String) = listOf(live).also { assertEquals("album", id) }
        override suspend fun lyrics(cookie: String, song: Song) = when (song.id) {
            "1" -> "[00:01]<00:01>あ<00:02>お</00:03>\n[00:01]a o\n[00:01]蓝"
            "2" -> "无时间的测试句"
            "3" -> " "
            "4" -> "[00:01]"
            else -> error("模拟取词失败")
        }
    }

    private inline fun withLibrary(block: (AppDatabase) -> Unit) {
        val db = Room.databaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java, "choice.db").build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    @Test fun titleRetainsBothRecordings() = runBlocking {
        assertEquals(listOf(studio, live), provider.findLyrics("", LyricField.Title, " 纸风车 ").songs)
    }

    @Test fun emptyDefaultNeedsExplicitSecondConfirmation() = runBlocking {
        assertNull(confirmedLyrics(null, false) { "" })
        assertNull(confirmedLyrics(null, false) { "  " })
        assertEquals("", confirmedLyrics(null, true) { error("无需重新请求") }?.raw)
        assertEquals(choice.raw, confirmedLyrics(null, false) { choice.raw }?.raw)
    }

    @Test fun placeholderSidecarCannotRemoveSelection() = runBlocking {
        assertNull(confirmedLyrics(null, false) { "[00:01]" })
        assertNull(confirmedLyrics(null, false) { "[ti:纸风车]\n[ar:样本乐队]\n[00:01]  \n[00:02]" })
        assertNull(confirmedLyrics(null, false) { "[ar:样本乐队]" })
        assertEquals("测试原词", confirmedLyrics(null, false) { "测试原词" }?.raw)
    }

    @Test fun manualAndInstrumentalDoNotRefetchOrWriteDefault() = runBlocking {
        assertEquals("", confirmedLyrics(LyricChoice.Instrumental, false) { error("不应联网") }?.raw)
        assertEquals(choice.raw, confirmedLyrics(choice, false) { error("不应联网") }?.raw)
    }

    @Test fun artistAndAlbumUseTheirOwnCatalogs() = runBlocking {
        val artist = provider.findLyrics("", LyricField.Artist, studio.artist).groups.single()
        val album = provider.findLyrics("", LyricField.Album, live.album).groups.single()
        assertEquals(listOf(studio, live), provider.findLyrics("", LyricField.Artist, artist.name, artist).songs)
        assertEquals(listOf(live), provider.findLyrics("", LyricField.Album, album.name, album).songs)
    }

    @Test fun previewHasTimingAndBothLayersWithoutSaving() = runBlocking {
        withLibrary { db ->
            val preview = provider.previewLyrics("", studio, LyricTextPrefs())
            val line = preview.parsed.lines.single()
            assertEquals(listOf(1000L, 2000L), line.words.map { it.startMs })
            assertEquals("a o", line.romanization)
            assertEquals("蓝", line.translation)
            assertEquals(preview.choice.raw, preview.parsed.raw)
            assertNull(db.dao().lyricChoice(studio))
        }
    }

    @Test fun failedPreviewAndOversizeWriteKeepPreviousChoice() = runBlocking {
        withLibrary { db ->
            val dao = db.dao()
            dao.saveLyricChoice(studio, choice)
            for (id in listOf("3", "4", "5")) {
                assertTrue(runCatching { provider.previewLyrics("", studio.copy(id = id), LyricTextPrefs()) }.isFailure)
            }
            assertTrue(runCatching { dao.saveLyricChoice(studio, choice.copy(raw = "大".repeat(LocalLrc.MAX_BYTES))) }.isFailure)
            assertEquals(choice, dao.lyricChoice(studio))
        }
    }

    @Test fun separateRecordingsSurviveReopenAndRestoreIndependently() = runBlocking {
        val other = provider.previewLyrics("", live, LyricTextPrefs()).choice
        withLibrary { db ->
            db.dao().saveLyricChoice(studio, choice)
            db.dao().saveLyricChoice(live, other)
        }
        withLibrary { db ->
            val dao = db.dao()
            assertEquals(choice, dao.lyricChoice(studio.copy(name = "重命名")))
            assertEquals(other, dao.lyricChoice(live))
            assertNull(dao.lyricChoice(studio.copy(source = "another")))
            dao.saveLyricChoice(live, LyricChoice.Instrumental)
            dao.saveLyricChoice(studio, null)
        }
        withLibrary { db ->
            assertNull(db.dao().lyricChoice(studio))
            assertEquals(LyricChoice.Instrumental, db.dao().lyricChoice(live))
        }
    }

    @Test fun noAmbiguousKeysOrLiveStreams() = runBlocking {
        withLibrary { db ->
            for (song in listOf(studio.copy(id = ""), studio.copy(source = ""), live.copy(extra = mapOf("live" to "1")))) {
                assertTrue(runCatching { db.dao().saveLyricChoice(song, choice) }.isFailure)
            }
        }
    }
}
