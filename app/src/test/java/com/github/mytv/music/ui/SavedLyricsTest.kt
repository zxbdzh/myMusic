package com.github.mytv.music.ui

import android.app.Application
import androidx.compose.ui.graphics.Color
import com.github.mytv.music.data.AppDatabase
import com.github.mytv.music.data.DOWNLOAD_DONE
import com.github.mytv.music.data.DownloadRecord
import com.github.mytv.music.data.webdav.WebDavAccountInfo
import com.github.mytv.music.data.SettingsStore
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.SyncAccountEntity
import com.github.mytv.music.ui.library.cardSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class SavedLyricsTest {
    private val song = Song("alpha", "北岸", "Demo", duration = 60, source = "sample", url = "temporary")
    private val lyrics = listOf(
        LyricLine(1000, "A", translation = "甲", romanization = "a"),
        LyricLine(3000, ""),
        LyricLine(42000, "A", translation = "乙"),
    )
    private val lines = lyricSelection(song, "user", lyrics, listOf(2, 1, 0, 2))

    @Test fun repeatedAndBlankLines() {
        assertEquals(listOf("甲", "乙"), lines.map { it.translation })
        assertEquals(listOf(1000L, 42000L), lines.map { it.timeMs })
        assertNotEquals(lines.first().key, lines.last().key)
        assertEquals("", lines.first().song.url)
        assertEquals(lines.first().key, lines.first().copy(translation = "新版").key)
    }

    @Test fun offsetAppliedOnceAtReplay() {
        val line = lines.first()
        assertEquals(0L, line.position(-5000))
        assertEquals(2250L, line.position(1250))
        assertEquals(1000L, line.position(0))
        assertEquals(60200L, lines.last().position(18200))
        assertNull(lines.last().position(19000))
        assertNull(line.copy(timeMs = -1).position(1234))
    }

    @Test fun lookupAndRecordingIsolation() {
        val line = lines.last()
        assertTrue(line.matches("北岸"))
        assertTrue(line.matches("demo"))
        assertFalse(line.matches("甲"))
        val others = listOf(line.copy(song = song.copy(id = "beta")), line.copy(song = song.copy(source = "other")), line.copy(owner = "two"))
        assertTrue(others.none { line.sameRecording(it) || line.key == it.key })
        val card = line.cardSession(others + lines.reversed(), Color.Blue)
        assertEquals(listOf("甲", "乙"), card.lines.map { it.sub })
        assertEquals(setOf(1), card.selected)
        assertTrue(card.fromFavorites)
    }

    @Test fun accountsDoNotFollowDisplayNamesOrOtherProviders() {
        val sync = SyncAccountEntity("test", remoteId = "one", accountLabel = "Demo")
        fun key(account: SyncAccountEntity?, cookie: String, irrelevant: String = "") =
            LyricAccounts(account, mapOf("sample" to cookie, "other" to irrelevant)).owner("sample")
        assertNotEquals(key(sync, "a"), key(null, "a"))
        assertNotEquals(key(sync, "a"), key(sync.copy(remoteId = "two"), "a"))
        assertNotEquals(key(sync, "a"), key(sync, "b"))
        assertEquals(key(sync, "a"), key(sync.copy(updatedAt = 22), "a", "b"))
    }

    @Test fun noInventedPositionsOrIdentities() {
        val plain = listOf(LyricLine(-1, "X"), LyricLine(-1, "X"))
        assertEquals(2, lyricSelection(song, "user", plain, listOf(0, 1)).distinctBy { it.key }.size)
        assertTrue(lyricSelection(song.copy(id = ""), "user", lyrics, listOf(0)).isEmpty())
        assertTrue(lyricSelection(song.copy(extra = mapOf("live" to "1")), "user", lyrics, listOf(0)).isEmpty())
    }

    @Test fun credentialRefreshKeepsTheSameUser() {
        fun owner(cookie: String) = LyricAccounts(null, mapOf("qq" to cookie)).owner("qq")
        assertEquals(owner("uin=31; token=one"), owner("token=two; uin=31"))
        assertNotEquals(owner("uin=31"), owner("uin=35"))
        assertNotEquals(owner("uin=0; token=one"), owner("uin=0; token=two"))
    }

    @Test fun sameServerDifferentUsersAndDownloads() {
        val sync = SyncAccountEntity("webdav", remoteId = "folder/test.json")
        val info = WebDavAccountInfo("https://example.invalid", "A", "folder", false, true, false)
        fun owner(name: String) = LyricAccounts(sync, emptyMap(), info.copy(username = name)).owner("local")
        assertNotEquals(owner("A"), owner("B"))
        val record = DownloadRecord(song.key, "", "a.wav", DOWNLOAD_DONE, 1)
        val stamp = listOf(record).lyricDownload(song, record.path)
        assertNotNull(stamp)
        assertEquals(song.key, song.lyricRecording(null))
        assertNotEquals(song.key, song.lyricRecording(stamp))
        assertNotEquals(stamp, listOf(record.copy(updatedAt = 2)).lyricDownload(song, record.path))
        assertNull(listOf(record, record.copy(key = "b")).lyricDownload(song, record.path))
        assertFalse(lines.first().sameRecording(lines.last().copy(download = stamp)))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], manifest = Config.NONE, application = Application::class)
class SavedLyricsStoreTest {
    @Test fun reopenRemoveAndRejectStaleAccount() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val settings = SettingsStore(context)
        val song = Song("101", "北岸", "Demo", source = "sample")
        val db = AppDatabase.create(context)
        val store = SavedLyrics(db, settings, MutableStateFlow(null))
        val owner = store.accounts.first().owner(song.source)
        val lines = lyricSelection(song, owner, listOf(LyricLine(500, "A"), LyricLine(700, "B")), listOf(0, 1))
        store.save(lines)
        store.save(lines)
        db.close()
        val reopened = AppDatabase.create(context)
        try {
            val restored = SavedLyrics(reopened, settings, MutableStateFlow(null))
            assertEquals(lines, restored.entries.first().sortedBy { it.timeMs })
            assertTrue(reopened.dao().songsOnce("favorite").isEmpty())
            settings.cookie(song.source, "test-session")
            assertTrue(restored.entries.first().isEmpty())
            assertFalse(restored.owns(lines.first()))
            assertTrue(runCatching { restored.remove(lines.first()) }.isFailure)
            assertTrue(runCatching { restored.save(lines) }.isFailure)
            settings.cookie(song.source, "")
            restored.remove(lines.first())
            assertEquals(listOf(lines.last()), restored.entries.first())
            settings.cookie("soda", "sessionid=first")
            val soda = restored.accounts.first().owner("soda")
            assertTrue(settings.rotateCookieIfCurrent("soda", "sessionid=first", mapOf("sessionid" to "second")))
            assertEquals(soda, restored.accounts.first().owner("soda"))
            settings.cookie("soda", "sessionid=third")
            assertNotEquals(soda, restored.accounts.first().owner("soda"))
        } finally {
            reopened.close()
        }
    }
}
