package com.github.mytv.music.data.native

import com.github.mytv.music.data.Song

/** 每个平台各持一份，只复用歌曲资料。歌单成员和顺序始终由本次平台响应决定。 */
internal class PlaylistSongCache(private val ttlMs: Long) {
    private data class Cached(val song: Song, val fetchedAt: Long)

    private val entries = object : LinkedHashMap<Pair<String, String>, Cached>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String>, Cached>) =
            size > 10_000
    }

    suspend fun resolve(
        cookie: String,
        ids: List<String>,
        now: Long = System.currentTimeMillis(),
        fetch: suspend (List<String>) -> List<Song>,
    ): List<Song> {
        val account = NativeCrypto.md5Hex(cookie)
        val songs = HashMap<String, Song>(ids.size)
        val missing = mutableListOf<String>()
        synchronized(entries) {
            for (id in ids) {
                val hit = entries[account to id]
                if (hit != null && now - hit.fetchedAt in 0 until ttlMs) {
                    songs[id] = hit.song
                } else {
                    missing += id
                }
            }
        }
        if (missing.isNotEmpty()) {
            // 所有批次都成功后才写缓存，调序和命中不延长单首资料的有效期。
            val fetched = fetch(missing).associateBy { it.id }
            check(missing.all { !fetched[it]?.name.isNullOrBlank() }) { "歌单歌曲资料不完整，请重试" }
            synchronized(entries) {
                for (id in missing) {
                    val song = fetched.getValue(id)
                    songs[id] = song
                    if (song.artist.isNotBlank() && song.duration > 0) entries[account to id] = Cached(song, now)
                }
            }
        }
        return ids.map(songs::getValue)
    }
}
