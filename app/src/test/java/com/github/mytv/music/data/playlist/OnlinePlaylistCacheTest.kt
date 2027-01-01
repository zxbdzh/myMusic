package com.github.mytv.music.data.playlist

import com.github.mytv.music.data.Playlist
import com.github.mytv.music.data.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class OnlinePlaylistCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val item = Playlist(id = "../shared", name = "自建", trackCount = 2)
    private val tracks = listOf(Song(id = "2", source = "one"), Song(id = "1", source = "one"))

    @Test fun restartPreservesOrderAndIsolatesAccountsAndSources() = runBlocking {
        val first = OnlinePlaylistCache(temp.root).account("one", "fixture-A")
        first.savePlaylists(listOf(item))
        first.saveSongs(item.id, tracks.map { it.copy(url = "https://invalid.test/audio", extra = mapOf("lx_source" to "secret")) })
        val restart = OnlinePlaylistCache(temp.root)
        val same = restart.account("one", "fixture-A")
        assertEquals(listOf(item), same.playlists())
        assertEquals(tracks, same.songs(item.id))
        assertNull(same.songs("unseen"))
        for (other in listOf(restart.account("two", "fixture-A"), restart.account("one", "fixture-B"))) {
            assertTrue(other.playlists().isEmpty())
            assertNull(other.songs(item.id))
            other.saveSongs(item.id, tracks.reversed())
        }
        assertEquals(tracks, same.songs(item.id))
        assertFalse(temp.root.walk().any { "fixture-A" in it.name || it.isFile && "audio" in it.readText() })
    }

    @Test fun rejectsIncompleteResponses() {
        assertFalse(item.hasCompleteTracks(emptyList()))
        assertFalse(item.hasCompleteTracks(tracks.take(1)))
        assertFalse(item.hasCompleteTracks(tracks + Song()))
        assertFalse(item.copy(trackCount = 0).hasCompleteTracks(tracks.take(1), previousCount = 2))
        assertTrue(item.copy(trackCount = 1).hasCompleteTracks(tracks.take(1), previousCount = 2))
        assertTrue(item.hasCompleteTracks(tracks))
        assertTrue(item.hasCompleteTracks(tracks + Song(id = "3")))
    }

    // Windows 的 File.renameTo 不能覆盖已有文件，Robolectric 用 API 23 的备份实现验证替换。
    @Config(sdk = [23])
    @Test fun brokenFileIsAMissAndCanBeReplaced() = runBlocking {
        val account = OnlinePlaylistCache(temp.root).account("one", "fixture-A")
        account.saveSongs(item.id, tracks)
        temp.root.walk().single { it.isFile }.writeText("[")
        assertNull(account.songs(item.id))
        account.saveSongs(item.id, tracks.reversed())
        assertEquals(tracks.reversed(), account.songs(item.id))
    }
}
