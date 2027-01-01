package com.github.mytv.music.data.playlist

import android.util.AtomicFile
import com.github.mytv.music.data.Playlist
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.favoriteCredentialFingerprint
import com.github.mytv.music.data.local.forStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** 只保存平台账号的浏览资料，不进本地歌单、同步或下载队列。 */
internal class OnlinePlaylistCache(private val root: File) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    // 平台可能用相同 id 表示不同账号的「我喜欢」，目录名也不能包含原始登录凭据。
    fun account(provider: String, cookie: String): Account {
        require(provider.isNotBlank() && cookie.isNotBlank())
        return Account(File(root, favoriteCredentialFingerprint("${provider.length}:$provider$cookie")))
    }

    inner class Account(private val dir: File) {
        private val index = File(dir, "playlists.json")
        private fun tracks(id: String) = File(dir, favoriteCredentialFingerprint(id) + ".json")

        suspend fun playlists(): List<Playlist> = read<Playlist>(index).orEmpty()
        suspend fun songs(id: String): List<Song>? = read<Song>(tracks(id))

        suspend fun savePlaylists(items: List<Playlist>) = write(index) {
            json.encodeToString(items.map { Playlist(id = it.id, name = it.name, trackCount = it.trackCount) })
        }

        suspend fun saveSongs(id: String, songs: List<Song>) = write(tracks(id)) {
            json.encodeToString(songs.map { it.forStorage() })
        }
    }

    private suspend inline fun <reified T> read(file: File): List<T>? = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                json.decodeFromString<List<T>>(AtomicFile(file).readFully().decodeToString())
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    private suspend fun write(file: File, encode: () -> String) = withContext(Dispatchers.IO) {
        lock.withLock {
            // 写入中断时仍能打开上次完整版本，空间不足也不影响本次在线浏览。
            val atomic = AtomicFile(file)
            try {
                val bytes = encode().encodeToByteArray()
                val stream = atomic.startWrite()
                try {
                    stream.write(bytes)
                    atomic.finishWrite(stream)
                } catch (failure: Throwable) {
                    atomic.failWrite(stream)
                    throw failure
                }
            } catch (_: IOException) {
                // 缓存不可写，保留旧文件。
            }
        }
    }
}

// 部分平台失败时返回空列表或只返回第一页，不能把它当成完整结果覆盖旧数据。
internal fun Playlist.hasCompleteTracks(songs: List<Song>, previousCount: Int = 0): Boolean {
    val expected = if (trackCount > 0) trackCount else previousCount
    return songs.isNotEmpty() && songs.size >= expected && songs.all { it.id.isNotBlank() }
}
