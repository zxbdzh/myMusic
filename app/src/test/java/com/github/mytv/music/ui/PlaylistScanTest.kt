package com.github.mytv.music.ui

import android.app.Application
import com.github.mytv.music.data.Playlist
import com.github.mytv.music.data.PlaylistEntity
import com.github.mytv.music.data.ProviderInfo
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.native.BaseNativeProvider
import com.github.mytv.music.data.native.playlistKey
import com.github.mytv.music.data.native.qqFavoritePages
import com.github.mytv.music.data.subsonic.SubsonicMapper
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaylistScanTest {
    private val rows = listOf("a", "b", "c").map { LocalPlaylistSummary(it, it, 1, 7, false, "p", it) }
    private val found = Membership(true, true)
    private val absent = Membership(false, false)
    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("scan", 0)

    @Test fun priorityRejectsPreviousAnswerAndReturnsToQueue() = runTest {
        val scan = PlaylistScan(rows)
        scan.check(rows[0]) { scan.prioritize("c"); found }
        assertNull(scan.result("a"))
        assertEquals(rows[2], scan.next)
        scan.check(rows[2]) { absent }
        assertEquals(rows[0], scan.next)
        assertEquals(absent, scan.result("c"))
    }

    @Test fun pauseSurvivesRestartAndAllowsOneCheck() = runTest {
        val scan = loadPlaylistScan(prefs, "one", rows)
        scan.check(rows[0]) { found }
        scan.check(rows[1]) { scan.pause(); absent }
        val restart = loadPlaylistScan(prefs, "one", rows)
        assertTrue(restart.paused)
        assertNull(restart.next)
        assertEquals(found, restart.result("a"))
        restart.prioritize("c")
        restart.check(rows[2]) { absent }
        assertNull(restart.next)
        restart.resume()
        assertEquals(rows[1], restart.next)
    }

    @Test fun networkFailureStaysUnknownAndRetryOnlyReadsFailedRows() = runTest {
        val scan = loadPlaylistScan(prefs, "two", rows)
        scan.check(rows[0]) { found }
        scan.check(rows[1]) { throw IOException() }
        scan.check(rows[2]) { absent }
        assertNull(scan.next)
        val restart = loadPlaylistScan(prefs, "two", rows)
        assertEquals(1, restart.failures)
        assertNull(restart.result("b"))
        restart.retry()
        assertEquals(rows[1], restart.next)
        restart.check(rows[1]) { found }
        assertEquals("重试后已查完 3/3", restart.label)
    }

    @Test fun timeoutIsRetryableAndCancellationIsNotFailure() = runTest {
        val scan = PlaylistScan(rows)
        scan.check(rows[0]) { delay(50_000); found }
        assertTrue(scan.failed("a"))
        val job = launch {
            scan.check(rows[1]) {
                coroutineContext[kotlinx.coroutines.Job]!!.cancel(CancellationException())
                found
            }
        }
        job.join()
        assertNull(scan.result("b"))
        assertFalse(scan.failed("b"))
    }

    @Test fun songAccountAndRebindingAreIsolated() = runTest {
        fun key(song: String, user: String) = scanKey(setOf(song), mapOf("p" to user))
        val original = key("p:1", "account-a")
        assertFalse(original.contains("account-a"))
        loadPlaylistScan(prefs, original, rows).check(rows.first()) { found }
        assertEquals(0, loadPlaylistScan(prefs, key("p:1", "account-b"), rows).done)
        assertEquals(0, loadPlaylistScan(prefs, key("p:2", "account-a"), rows).done)
        val rebound = rows.map { it.copy(linkId = "new") }
        assertEquals(0, loadPlaylistScan(prefs, original, rebound).done)
        assertEquals(1, loadPlaylistScan(prefs, original, rows).done)
    }

    @Test fun pendingOnlyChecksAndNeverToggles() {
        var checked = 0
        val row = PlaylistCheck(false, verify = { checked++ })
        assertEquals("还没查完", row.section)
        row.verify!!.invoke()
        assertEquals(1, checked)
        assertEquals("已收录", PlaylistCheck(true, locked = true).section)
        assertEquals("未收录", PlaylistCheck(false).section)
    }

    @Test fun staleEditTargetIsRejected() {
        val row = rows.first()
        val entity = PlaylistEntity("a", "a", 7, 7, linkProvider = "p", linkId = "a")
        assertTrue(row.matches(entity))
        assertTrue(row.matches(entity.copy(dirty = false)))
        assertFalse(row.matches(entity.copy(deletedAt = 9)))
        assertFalse(row.matches(entity.copy(linkId = "b")))
        assertFalse(row.matches(entity.copy(updatedAt = 8)))
        assertFalse(row.matches(entity.copy(linkSyncedAt = 8)))
        assertFalse(row.matches(null))
    }

    @Test fun retryWhilePausedDoesNotResumeUntouchedRows() = runTest {
        val scan = PlaylistScan(rows)
        scan.check(rows[0]) { throw IOException() }
        scan.check(rows[1]) { throw IOException() }
        scan.pause()
        scan.retry()
        assertEquals(rows[0], scan.next)
        scan.check(rows[0]) { absent }
        scan.check(rows[1]) { found }
        assertTrue(scan.paused)
        assertEquals(2, scan.done)
        assertNull(scan.next)
        scan.resume()
        assertEquals(rows[2], scan.next)
    }

    @Test fun serverPlaylistDistinguishesMissingAndExplicitZero() {
        fun summary(count: Int?) = SubsonicMapper.playlist(buildJsonObject {
            put("id", "demo")
            if (count != null) put("songCount", count)
        }, "server", "playlist") { _, _ -> "" }!!
        assertNull(summary(null).extra["confirmed_empty"])
        assertNull(summary(1).extra["confirmed_empty"])
        assertEquals("1", summary(0).extra["confirmed_empty"])
    }

    @Test fun onlyExplicitlyEmptyListsAllowRestoringLastTrack() = runTest {
        var extra = emptyMap<String, String>()
        var restored = false
        val provider = object : BaseNativeProvider(ProviderInfo(id = "mhub", userPlaylists = true, playlistWrite = true)) {
            override suspend fun playlistSongs(cookie: String, id: String) = emptyList<Song>()
            override suspend fun userPlaylists(cookie: String, page: Int, limit: Int) = listOf(Playlist(id = "a", extra = extra))
            override suspend fun playlistWritable(cookie: String, id: String) = true
            override suspend fun addPlaylistTracks(cookie: String, playlistId: String, songs: List<Song>) { restored = songs == listOf(a) }
        }
        suspend fun undo() = provider.editCheckedTracks("a", "test", setOf(a.playlistKey), false, listOf(a), { b }, { true })
        assertTrue(undo().isEmpty())
        assertFalse(restored)
        extra = mapOf("confirmed_empty" to "1")
        assertEquals(listOf(a), undo())
        assertTrue(restored)
    }

    @Test fun expiredResultsAreNotKeptAliveByPendingRows() = runTest {
        val scan = loadPlaylistScan(prefs, "old", rows)
        scan.check(rows[0]) { throw IOException() }
        scan.retry()
        scan.check(rows[0]) { found.copy(checkedAt = System.currentTimeMillis() - 960_000L) }
        scan.check(rows[1]) { found }
        scan.pause()
        val later = loadPlaylistScan(prefs, "old", rows)
        assertTrue(later.paused)
        assertNull(later.result("a"))
        assertEquals(found, later.result("b"))
        later.resume()
        assertEquals(rows[0], later.next)
        assertEquals("检查中 1/3", later.label)
    }

    @Test fun permissionFailureKeepsMembershipAndCanRetry() = runTest {
        val scan = PlaylistScan(rows.take(1))
        scan.check(rows.first()) { Membership(true, null) }
        assertEquals(true, scan.result("a")?.present)
        assertEquals(1, scan.failures)
        scan.retry()
        scan.check(rows.first()) { found }
        assertEquals(1, scan.done)
        assertEquals(0, scan.failures)
    }

    @Test fun qqFavoritesContinuePastThreeHundredAndStopOnDuplicate() = runTest {
        val first = List(300) { Song(id = it.toString(), source = "qq") }
        val last = Song(id = "301", source = "qq")
        assertEquals(last, qqFavoritePages { page -> 301 to if (page == 1) first else listOf(last) }.last())
        var calls = 0
        assertEquals(first, qqFavoritePages { check(++calls <= 2); 301 to first })
        assertEquals(2, calls)
    }

    private class TestProvider : BaseNativeProvider(ProviderInfo(id = "mhub", playlistWrite = true)) {
        var songs = listOf<Song>()
        var writable: Boolean? = true
        var confirmed = true
        var afterRead: () -> Unit = {}
        val writes = mutableListOf<List<Song>>()
        override suspend fun playlistSongs(cookie: String, id: String) = songs
        override suspend fun playlistContains(cookie: String, id: String, keys: Set<String>) = songs.any { it.playlistKey in keys }
        override suspend fun playlistWritable(cookie: String, id: String) = writable.also { afterRead() }
        override suspend fun addCheckedTracks(cookie: String, playlistId: String, songs: List<Song>): Boolean {
            writes.add(songs)
            return confirmed
        }
        override suspend fun removePlaylistTracks(cookie: String, playlistId: String, songs: List<Song>) { writes.add(songs) }
    }

    private val a = Song(id = "7", source = "mhub", extra = mapOf("platform" to "a"))
    private val b = a.copy(extra = mapOf("platform" to "b"))

    @Test fun sameIdOnAnotherPlatformCannotBeRemoved() = runTest {
        assertFalse(a.samePlaylistRecording(b))
        assertTrue(a.samePlaylistRecording(a.copy(name = "新标题")))
        val provider = TestProvider().apply { songs = listOf(b) }
        val result = provider.editCheckedTracks("x", "test", setOf(a.playlistKey), true, null, { a }, { true })
        assertTrue(result.isEmpty())
        assertTrue(provider.writes.isEmpty())
    }

    @Test fun undoOnlyReversesTheExactEditedVersion() = runTest {
        val provider = TestProvider()
        val keys = setOf(a.playlistKey, b.playlistKey)
        provider.songs = listOf(b)
        val removed = provider.editCheckedTracks("x", "test", keys, true, null, { a }, { true })
        provider.songs = emptyList()
        val restored = provider.editCheckedTracks("x", "test", keys, false, removed, { error("no rematch") }, { true })
        provider.songs = listOf(a, b)
        provider.editCheckedTracks("x", "test", keys, true, restored, { a }, { true })
        assertEquals(List(3) { listOf(b) }, provider.writes)
    }

    @Test fun switchedAccountClosedSheetOrUnknownPermissionsBlockBothWrites() = runTest {
        for (removing in listOf(true, false)) {
            val provider = TestProvider()
            if (removing) provider.songs = listOf(a)
            var account = "A"
            var open = true
            suspend fun edit() = provider.editCheckedTracks("x", "test", setOf(a.playlistKey), removing, null, { a }) {
                account == "A" && open
            }
            provider.afterRead = { account = "B" }
            assertTrue(edit().isEmpty())
            account = "A"
            provider.afterRead = { open = false }
            assertTrue(edit().isEmpty())
            open = true
            provider.afterRead = {}
            provider.writable = null
            assertTrue(edit().isEmpty())
            assertTrue(provider.writes.isEmpty())
        }
    }

    @Test fun duplicateAddDoesNotGrantUndo() = runTest {
        val provider = TestProvider().apply { confirmed = false }
        val changed = provider.editCheckedTracks("x", "test", setOf(a.playlistKey), false, null, { a }, { true })
        assertTrue(changed.isEmpty())
        assertEquals(1, provider.writes.size)
    }

    @Test fun partialResultsOnlyProvePresence() = runTest {
        val value = Song(id = "one", source = "p")
        var tracks = listOf(value)
        val provider = object : BaseNativeProvider(ProviderInfo(id = "p", userPlaylists = true)) {
            override suspend fun playlistSongs(cookie: String, id: String) = tracks
            override suspend fun userPlaylists(cookie: String, page: Int, limit: Int) = listOf(Playlist(id = "a", trackCount = 2))
        }
        fun keys() = setOf("other:one")
        assertEquals(true, provider.playlistContains("test", "a", keys() + value.key))
        assertNull(provider.playlistContains("test", "a", keys()))
        tracks = listOf(value, value)
        assertNull(provider.playlistContains("test", "a", keys()))
        tracks = listOf(value, value.copy(id = "two"))
        assertEquals(false, provider.playlistContains("test", "a", keys()))
        assertNull(provider.playlistContains("", "a", keys()))
    }
}
