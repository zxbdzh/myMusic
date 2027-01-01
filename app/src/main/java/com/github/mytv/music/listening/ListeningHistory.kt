package com.github.mytv.music.listening

import android.content.Context
import com.github.mytv.music.data.Song
import com.github.mytv.music.playback.PlaybackSpeed
import com.github.mytv.music.playback.QueueStore
import com.github.mytv.music.ui.LyricsParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

@Serializable
data class ListeningPoint(val chapter: Song, val positionMs: Long, val durationMs: Long, val updated: Long)

internal fun tonePosition(oldLyrics: String, newLyrics: String, at: Long, length: Long, newLength: Long): Pair<Long, Boolean> {
    val old = LyricsParser.parse(oldLyrics).lines
    val next = LyricsParser.parse(newLyrics).lines
    val index = LyricsParser.activeLineIndex(old, at)
    val sentence = old.getOrNull(index)?.text?.trim()
    if (!sentence.isNullOrEmpty()) {
        val occurrence = old.take(index).count { it.text.trim() == sentence }
        val match = next.filter { it.text.trim() == sentence }.getOrNull(occurrence)
        if (match != null && match.timeMs in 0 until newLength) return match.timeMs to false
    }
    val ratio = if (length > 0) at.toDouble() / length else 0.0
    return (newLength * ratio.coerceIn(0.0, 1.0)).toLong() to true
}

/** 书架跟随登录账号，游客、不同账号的队列和收听记录各自独立。 */
class ListeningHistory(private val context: Context) {
    private val prefs = context.getSharedPreferences("fanqie-session", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val stores = mutableMapOf<String, QueueStore>()
    val account = MutableStateFlow(prefs.getString("profile", "guest") ?: "guest")
    val points = MutableStateFlow(read())
    val name get() = prefs.getString("name", "").orEmpty()
    val signedIn get() = account.value != "guest"
    val books: QueueStore
        get() = synchronized(stores) {
            val profile = account.value
            stores.getOrPut(profile) { QueueStore(context, profile) }
        }
    var active: Boolean
        get() = prefs.getBoolean("active", false)
        set(value) { prefs.edit().putBoolean("active", value).apply() }
    var speed: Float
        get() = PlaybackSpeed.normalize(prefs.getFloat("speed." + account.value, PlaybackSpeed.DEFAULT), listening = true)
        set(value) {
            prefs.edit().putFloat("speed." + account.value, PlaybackSpeed.normalize(value, listening = true)).apply()
        }

    fun switch(id: String, name: String) {
        val profile = if (id.isEmpty()) "guest" else MessageDigest.getInstance("SHA-256")
            .digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        prefs.edit().putString("profile", profile).putString("name", name).apply()
        account.value = profile
        points.value = read()
    }

    fun point(id: String) = points.value.firstOrNull { it.chapter.albumId == id }

    internal var onSave: ((ListeningPoint) -> Unit)? = null

    internal fun receive(book: String, mark: Mark) {
        val prior = point(book)?.chapter
        val id = "$book-${mark.chapter}"
        val chapter = Song(source = FANQIE, id = id, albumId = book, artist = prior?.artist ?: book,
            name = prior?.takeIf { it.id == id }?.name ?: mark.chapter, cover = prior?.cover.orEmpty(),
            extra = mapOf("profile" to account.value, "tone" to mark.tone, "imported" to "true"))
        store(ListeningPoint(chapter, mark.positionMs, mark.durationMs, mark.updated))
    }

    fun save(song: Song, position: Long, duration: Long, advance: Boolean = false) {
        if (!song.isChapter || song.extra["profile"] != account.value) return
        val old = point(song.albumId)
        if (!advance && position <= 0 && old?.chapter?.key == song.key && old.positionMs > 0) return
        // 刚拉取了新位置时，暂停队列的旧游标仍可能因切歌、退出回调而保存。超过跟来的位置才算
        // 本机自己的进度，此时摘掉 imported，否则同步层会一直把这一章当成外来进度不上传。
        // 拖动进度、切歌这类主动操作（advance）始终算本机进度，同时摘掉 imported：否则往回拖之后
        // 非主动保存会被「没越过跟来的位置」一直挡住，直到重新听回原处才恢复上传。
        var current = song
        if (old?.chapter?.extra?.get("imported") == "true") {
            if (!advance && (old.chapter.id != song.id || position <= old.positionMs)) return
            current = song.copy(extra = song.extra - "imported")
        }
        val record = ListeningPoint(current.copy(url = ""), position.coerceAtLeast(0), duration.coerceAtLeast(0), System.currentTimeMillis())
        store(record)
        onSave?.invoke(record)
    }

    private fun store(record: ListeningPoint) {
        val book = record.chapter.albumId
        points.value = (listOf(record) + points.value.filterNot { it.chapter.albumId == book }).sortedByDescending { it.updated }
        prefs.edit().putString("heard.${account.value}.$book", json.encodeToString(record)).apply()
    }

    private fun read(): List<ListeningPoint> = prefs.all.filterKeys { it.startsWith("heard.${account.value}.") }
        .values.mapNotNull { runCatching { json.decodeFromString<ListeningPoint>(it as String) }.getOrNull() }
        .sortedByDescending { it.updated }
}
