package com.github.mytv.music.data.native

import com.github.mytv.music.ui.CollectionUiState
import com.github.mytv.music.ui.withSongResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NeteasePlaylistRefreshTest {
    private val original = (1..2000).toList()
    private var ids = original
    private val batches = mutableListOf<List<Int>>()
    private var reads = 0
    private var page = CollectionUiState()
    private var failBatch = 0
    private var details: (List<Int>) -> List<Int> = { it }
    private var tracks: (Int) -> List<Int> = { ids }
    private val provider = object : NetEaseProvider() {
        override suspend fun weapiPost(
            url: String, body: JsonObject, cookie: String, sendCookie: Boolean,
            randomIp: Boolean, throwOnError: Boolean,
        ): NativeResponse {
            val data = when {
                url.endsWith("/playlist/detail") -> {
                    reads++
                    val refs = tracks(reads).joinToString { """{"id":$it}""" }
                    """{"code":200,"playlist":{"id":7,"trackCount":${ids.size},"trackIds":[$refs]}}"""
                }
                url.endsWith("/song/detail") -> {
                    val batch = Json.decodeFromString<List<String>>(body.getValue("ids").jsonPrimitive.content).map { it.toInt() }
                    batches += batch
                    if (failBatch == batches.size) throw IOException("offline")
                    val songs = details(batch).joinToString { """{"id":$it,"name":"歌$it","ar":[{"name":"歌手"}],"dt":120000}""" }
                    """{"code":200,"songs":[$songs]}"""
                }
                else -> error(url)
            }
            return NativeResponse(data, emptyMap(), 200)
        }
    }

    private suspend fun refresh(next: List<Int>, expected: List<Int>, expectedReads: Int = 1) {
        ids = next
        batches.clear()
        reads = 0
        page = page.withSongResult(Result.success(provider.playlistSongs("", "7")))
        val songs = page.songs
        println("size=${songs.size} reads=$reads details=${batches.sumOf { it.size }} batches=${batches.map { it.size }}")
        assertEquals(ids, songs.map { it.id.toInt() })
        assertEquals(expectedReads, reads)
        assertEquals(expected.chunked(500), batches)
    }

    @Test fun refreshLargePlaylist() = runBlocking {
        refresh(original, original)
        val added = original + listOf(2001, 2002, 2003)
        refresh(added, listOf(2001, 2002, 2003))
        refresh(added.reversed(), emptyList())
        refresh(listOf(2004) + added.reversed().drop(1), listOf(2004))
        refresh(original.reversed(), emptyList())
        refresh(original, emptyList())
    }

    @Test fun interruptedRefresh() = runBlocking {
        refresh(original, original)
        failBatch = 2
        ids = (1..2501).toList()
        batches.clear()
        val result = runCatching { provider.playlistSongs("", "7") }
        page = page.withSongResult(result)
        println("offline page=${page.songs.size} originalOrder=${page.songs.map { it.id.toInt() } == original}")
        println("offline returned=${result.getOrNull()?.size} failure=${result.exceptionOrNull()} batches=${batches.map { it.size }}")
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(original, page.songs.map { it.id.toInt() })
        assertEquals("offline", page.error)
        assertEquals((2001..2501).toList().chunked(500), batches)
        failBatch = 0
        refresh(original, emptyList())
        refresh((1..2501).toList(), (2001..2501).toList())
    }

    @Test fun repeatedResponse() = runBlocking {
        refresh(original, original)
        tracks = { if (it == 1) listOf(3, 2, 2, 2001, 2002) else ids }
        details = { it.reversed() + it.first() }
        refresh(listOf(3, 2, 1, 2001, 2002), listOf(2001, 2002), expectedReads = 2)
    }

    @Test fun incompleteListOrMissingDetailNeverReturnsAPartialPlaylist() = runBlocking {
        refresh(original, original)
        tracks = { ids.dropLast(1) }
        batches.clear()
        reads = 0
        val incomplete = runCatching { provider.playlistSongs("", "7") }
        assertTrue(incomplete.exceptionOrNull() is IllegalStateException)
        assertEquals(page.songs, page.withSongResult(incomplete).songs)
        assertEquals(2, reads)
        assertTrue(batches.isEmpty())
        tracks = { ids }
        ids = listOf(3, 2001, 2002)
        details = { listOf(2001, 2001) }
        val missing = runCatching { provider.playlistSongs("", "7") }
        assertTrue(missing.exceptionOrNull() is IllegalStateException)
        assertEquals(page.songs, page.withSongResult(missing).songs)
        details = { it }
        refresh(original, emptyList())
        refresh(listOf(3, 2001, 2002), listOf(2001, 2002))
    }

    @Test fun partialSampleDoesNotReplaceOrLimitTheFullList() = runBlocking {
        ids = listOf(4, 2, 3, 1)
        assertEquals(listOf("4", "2"), provider.playlistSamples("", "7", 2).map { it.id })
        assertEquals(listOf(listOf(4, 2)), batches)
        refresh(ids, listOf(3, 1))
        tracks = { listOf(4, 2, 2, 3, 1) }
        refresh(ids, emptyList())
        tracks = { ids }
        refresh(emptyList(), emptyList())
    }
}
