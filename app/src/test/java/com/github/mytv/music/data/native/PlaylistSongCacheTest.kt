package com.github.mytv.music.data.native

import com.github.mytv.music.data.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections

class PlaylistSongCacheTest {
    @Test fun onlyMissingOrExpiredDetailsAreRequested() = runBlocking {
        val cache = PlaylistSongCache(ttlMs = 100)
        suspend fun load(now: Long, ids: String, expected: String, account: String = "a") {
            val requests = mutableListOf<String>()
            val order = ids.map { it.toString() }
            val songs = cache.resolve(account, order, now) { missing ->
                requests += missing
                missing.reversed().map {
                    val artist = if (it == "2" && now == 0L) "" else "歌手"
                    Song(id = it, name = "歌$it", artist = artist, duration = 123)
                }
            }
            assertEquals(expected.map { it.toString() }, requests)
            assertEquals(order, songs.map { it.id })
        }
        load(0, "12", "12")
        load(50, "321", "32")
        load(99, "132", "")
        load(100, "132", "1")
        load(101, "132", "132", account = "b")
    }

    @Test fun jamendoConfirmsOrderAndOnlyFetchesMissingTracks() = runBlocking {
        var ids = listOf(1, 2, 3)
        var confirmed = ids
        var reads = 0
        val requests = Collections.synchronizedList(mutableListOf<Int>())
        val provider = object : JamendoProvider() {
            override suspend fun apiGet(cookie: String, url: String, path: String): String {
                if (path == "/api/playlists") {
                    val tracks = if (reads++ % 2 == 0) ids else confirmed
                    val refs = tracks.joinToString { """{"id":$it}""" }
                    return """[{"id":7,"tracks":[$refs]}]"""
                }
                check(path == "/api/tracks")
                val id = url.substringAfter("?id=").toInt()
                requests.add(id)
                if (id == 9) throw IOException("offline")
                return """[{"id":$id,"name":"歌$id","artist":{"name":"歌手"},"album":{"name":"专辑"},
                    "duration":120,"stream":{"mp3":"https://example.invalid/$id"}}]"""
            }
        }
        suspend fun refresh(next: List<Int>, second: List<Int> = next): List<Int> {
            ids = next
            confirmed = second
            requests.clear()
            return provider.playlistSongs("", "7").map { it.id.toInt() }
        }
        assertEquals(ids, refresh(ids))
        assertEquals(listOf(3, 2, 1), refresh(listOf(3, 2, 1)))
        assertTrue(requests.isEmpty())
        assertEquals(listOf(4, 1), refresh(listOf(4, 1, 1)))
        assertEquals(listOf(4), requests)
        assertTrue(runCatching { refresh(listOf(1), listOf(1, 2)) }.exceptionOrNull() is IllegalStateException)
        assertTrue(requests.isEmpty())
        assertTrue(runCatching { refresh(listOf(1, 9)) }.exceptionOrNull() is IOException)
    }
}
