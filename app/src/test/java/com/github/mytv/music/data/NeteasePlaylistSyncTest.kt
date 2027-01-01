package com.github.mytv.music.data

import android.app.Application
import androidx.room.Room
import com.github.mytv.music.data.native.NetEaseProvider
import com.github.mytv.music.playback.PlaybackOrigin
import com.github.mytv.music.playback.QueueStore
import com.github.mytv.music.playback.SavedCursor
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.github.mytv.music.data.native.NativeResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], manifest = Config.NONE, application = Application::class)
class NeteasePlaylistSyncTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val dao = db.library()
    private val queue = QueueStore(context)
    private suspend fun readSongs(
        raw: String, limit: Int, fetch: (List<String>) -> List<Song>,
    ): List<Song> {
        val provider = object : NetEaseProvider() {
            override suspend fun weapiPost(
                url: String, body: JsonObject, cookie: String, sendCookie: Boolean,
                randomIp: Boolean, throwOnError: Boolean,
            ): NativeResponse {
                if (url.endsWith("/playlist/detail")) return NativeResponse(raw, emptyMap(), 200)
                check(url.endsWith("/song/detail"))
                val batch = Json.decodeFromString<List<String>>(body.getValue("ids").jsonPrimitive.content)
                val songs = fetch(batch).joinToString { """{"id":${it.id},"name":"${it.name}"}""" }
                return NativeResponse("""{"code":200,"songs":[$songs]}""", emptyMap(), 200)
            }
        }
        val result = if (limit > 0) provider.playlistSamples("", "123", limit)
            else provider.boundPlaylistSongs("", "123")
        return result.map { Song(id = it.id, name = it.name, source = it.source) }
    }
    private val playlist = PlaylistEntity("local", "测试", 1, 1, dirty = false,
        linkProvider = "netease", linkId = "123", linkSyncedAt = 10)
    private val ids = (1..1200).map { it.toString() }
    private fun song(id: String) = Song(id = id, name = "测试$id", source = "netease")
    private fun entry(id: String, index: Int, song: Song) = PlaylistEntryEntity(id, index, song.key, Json.encodeToString(song))
    private fun detail(tracks: List<String>, count: Int = tracks.size): String {
        val items = tracks.joinToString { """{"id":$it}""" }
        return """{"code":200,"playlist":{"id":123,"trackCount":$count,"trackIds":[$items]}}"""
    }

    @After fun close() = db.close()

    private suspend fun seedPlaylist() {
        val original = ids.map(::song)
        dao.putPlaylist(playlist)
        dao.replaceEntries(playlist.id, original.mapIndexed { i, s -> entry(playlist.id, i, s) })
        queue.saveQueue(original, PlaybackOrigin("local", playlist.id, playlist.name))
        queue.saveCursor(SavedCursor(original[749].key, 749, positionMs = 42000))
        val before = queue.load()!!
        assertEquals(original, before.songs)
        assertEquals(749, before.index)
        assertEquals(42000L, before.cursor.positionMs)
        assertEquals(1200, dao.entryCount())
    }

    @Test fun middleBatchFailureThenNetworkRecovery() = runBlocking {
        seedPlaylist()
        val before = queue.load()!!
        val entries = dao.entriesOnce(playlist.id)
        val calls = mutableListOf<List<String>>()
        suspend fun report(stage: String) {
            val playback = queue.load()!!
            val ranges = calls.map { "${it.first()}..${it.last()}" }
            println("$stage requests=$ranges local=${dao.entryCount()} queue=${playback.songs.size} " +
                "current=${playback.current.id} positionMs=${playback.cursor.positionMs} last=${dao.playlistOnce(playlist.id)!!.linkSyncedAt}")
        }
        report("initial")
        fun fetch(batch: List<String>, failing: Boolean): List<Song> {
            calls.add(batch)
            if (failing && batch.first() == "501") throw IOException("测试断网")
            return batch.map(::song)
        }
        // 对照旧逻辑，失败批次按空列表合并，随后恢复同一份测试数据。
        val partial = ids.chunked(500).flatMap { runCatching { fetch(it, true) }.getOrDefault(emptyList()) }
        val old = db.applyBoundRefresh(playlist, partial, 20, ::entry) { true }!!.second
        assertEquals(BoundDiff(0, 500), old)
        assertEquals(700, dao.entryCount())
        assertEquals(20L, dao.playlistOnce(playlist.id)!!.linkSyncedAt)
        assertEquals(ids.chunked(500), calls)
        report("baseline=$old")
        dao.putPlaylist(playlist)
        dao.replaceEntries(playlist.id, entries)
        calls.clear()

        suspend fun sync(failing: Boolean): BoundDiff? {
            val songs = readSongs(detail(ids), 0) { fetch(it, failing) }
            return db.applyBoundRefresh(playlist, songs, if (failing) 20 else 30, ::entry) { true }?.second
        }
        val failure = runCatching { sync(true) }
        report("failure=$failure")
        assertEquals(1200, dao.entryCount())
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
        assertEquals(entries, dao.entriesOnce(playlist.id))
        assertEquals(playlist, dao.playlistOnce(playlist.id))
        assertEquals(before, queue.load())
        assertEquals(ids.chunked(500) + listOf(ids.subList(500, 1000)), calls)

        calls.clear()
        val result = sync(false)
        report("recovery=$result")
        assertEquals(BoundDiff(0, 0), result)
        assertEquals(ids.chunked(500), calls)
        assertEquals(entries, dao.entriesOnce(playlist.id))
        assertEquals(playlist.copy(linkSyncedAt = 30), dao.playlistOnce(playlist.id))
        assertEquals(before, queue.load())
    }

    @Test fun onlyMissingIdsAreRetriedAndOrderComesFromPlaylist() = runBlocking {
        val tracks = listOf("4", "1", "3", "2")
        val calls = mutableListOf<List<String>>()
        val songs = readSongs(detail(tracks), 0) { batch ->
            calls.add(batch)
            if (calls.size == 1) listOf("2", "4", "4", "99").map(::song) else batch.reversed().map(::song)
        }
        assertEquals(listOf(tracks, listOf("1", "3")), calls)
        assertEquals(tracks.map(::song), songs)
    }

    @Test fun incompleteIndexCannotRemoveSongsButConfirmedRemovalStillApplies() = runBlocking {
        val remaining = listOf("1", "3")
        for (incomplete in listOf(detail(remaining, 3), detail(listOf("1", "3", "3")), detail(remaining, 0))) {
            val partial = runCatching { readSongs(incomplete, 0) { it.map(::song) } }
            assertTrue(partial.exceptionOrNull() is IllegalStateException)
        }
        val sample = readSongs(detail(remaining), 1) { it.map(::song) }
        assertEquals(listOf(song("1")), sample)
        assertTrue(runCatching { readSongs(detail(remaining, 3), 1) { it.map(::song) } }.isFailure)
        dao.putPlaylist(playlist)
        dao.replaceEntries(playlist.id, ids.take(3).mapIndexed { i, id -> entry(playlist.id, i, song(id)) })
        val complete = readSongs(detail(remaining), 0) { it.map(::song) }
        val result = db.applyBoundRefresh(playlist, complete, 20, ::entry) { true }
        assertEquals(BoundDiff(0, 1), result?.second)
        assertEquals(remaining.map { song(it).key }, dao.entriesOnce(playlist.id).map { it.songKey })
        assertEquals(20L, dao.playlistOnce(playlist.id)!!.linkSyncedAt)
    }

    @Test fun cancellationStopsFurtherBatches() = runBlocking {
        var requests = 0
        val result = runCatching {
            readSongs(detail(ids), 0) {
                if (++requests == 2) throw CancellationException()
                it.map(::song)
            }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(2, requests)
    }

    @Test fun cancellationOrAccountChangeDuringWriteRollsBackSongsAndTime() = runBlocking {
        seedPlaylist()
        val entries = dao.entriesOnce(playlist.id)
        val before = queue.load()!!
        val source = playlist.linkProvider
        val account = CookieSnapshot(mapOf(source to "test-a"), mapOf(source to 1L))
        val switched = account.copy(cookies = mapOf(source to "test-b"))
        val relogged = account.copy(updatedAt = mapOf(source to 2L))
        for ((scenario, current) in listOf("switch" to switched, "relogin" to relogged, "cancel" to account)) {
            var checks = 0
            val result = runCatching {
                coroutineScope {
                    db.applyBoundRefresh(playlist, listOf(song("3")), 20, ::entry) {
                        if (++checks == 1) return@applyBoundRefresh true
                        if (scenario == "cancel") currentCoroutineContext().cancel()
                        account.samePlaylistAccount(current, source)
                    }
                }
            }
            assertEquals(2, checks)
            if (scenario == "cancel") assertTrue(result.exceptionOrNull() is CancellationException)
            else assertEquals("账号已切换", result.exceptionOrNull()?.message)
            assertEquals(playlist, dao.playlistOnce(playlist.id))
            assertEquals(entries, dao.entriesOnce(playlist.id))
            assertEquals(before, queue.load())
            println("$scenario local=${dao.entryCount()} queue=${queue.load()!!.songs.size} last=${dao.playlistOnce(playlist.id)!!.linkSyncedAt}")
        }
    }
}
