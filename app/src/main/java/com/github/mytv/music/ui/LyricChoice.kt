package com.github.mytv.music.ui

import com.github.mytv.music.data.LyricTextPrefs
import com.github.mytv.music.data.MusicDao
import com.github.mytv.music.data.Playlist
import com.github.mytv.music.data.SavedSong
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.local.LocalLrc
import com.github.mytv.music.data.native.NativeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val BUCKET = "lyric_choice"

// 只存预览过的原文和版本标识，不存候选歌曲的播放地址、账号或临时授权。
@Serializable
internal data class LyricChoice(val key: String, val label: String, val raw: String) {
    init {
        require(label.isNotBlank())
        require(if (key.isEmpty()) raw.isEmpty() else raw.isNotBlank())
    }

    companion object {
        val Instrumental = LyricChoice("", "纯音乐", "")
    }
}

// 按实际音源的曲目 ID 区分录音，不能用聚合曲目、歌名或歌手当主键。
internal suspend fun MusicDao.lyricChoice(song: Song): LyricChoice? = withContext(Dispatchers.IO) {
    savedSong(BUCKET, song.key)?.let { Json.decodeFromString<LyricChoice>(it.payload) }
}

internal suspend fun MusicDao.saveLyricChoice(song: Song, choice: LyricChoice?) = withContext(Dispatchers.IO) {
    require(song.source.isNotBlank() && song.id.isNotBlank() && !song.isLive)
    if (choice == null) {
        remove(BUCKET, song.key)
    } else {
        val payload = Json.encodeToString(choice)
        require(payload.toByteArray().size <= LocalLrc.MAX_BYTES)
        save(SavedSong(song.key, BUCKET, payload, System.currentTimeMillis()))
    }
}

// 有时间标签却没有正文的占位文件不是歌词。没有时间轴时仍允许纯文本，跳过文件头。
private val header = Regex("""\[(?:ti|ar|al|by|offset|length|re|ve):[^]]*]""", RegexOption.IGNORE_CASE)

private fun ParsedLyrics.hasBody() = synced || (!LocalLrc.looksLikeLrc(raw) &&
    raw.lineSequence().any { header.replace(it, "").isNotBlank() })

// 平台缺词和网络故障都可能返回空串。null 表示保留选择，只有明确确认无词时才写入空结果。
internal suspend fun confirmedLyrics(
    choice: LyricChoice?,
    clearWithoutLyrics: Boolean,
    readDefault: suspend () -> String,
): ParsedLyrics? {
    val raw = choice?.raw ?: if (clearWithoutLyrics) "" else readDefault()
    return withContext(Dispatchers.Default) {
        LyricsParser.parse(raw).takeIf { choice != null || clearWithoutLyrics || it.hasBody() }
    }
}

internal enum class LyricField(val label: String) { Title("歌名"), Artist("歌手"), Album("专辑") }

internal data class LyricResults(val groups: List<Playlist> = emptyList(), val songs: List<Song> = emptyList())

internal suspend fun NativeProvider.findLyrics(
    cookie: String,
    field: LyricField,
    query: String,
    group: Playlist? = null,
): LyricResults {
    val keyword = query.trim()
    require(keyword.isNotEmpty())
    val songs = when (field) {
        LyricField.Title -> searchSongs(cookie, keyword)
        LyricField.Artist -> if (group == null) return LyricResults(groups = searchArtists(cookie, keyword))
            else artistSongs(cookie, group.id)
        LyricField.Album -> if (group == null) return LyricResults(groups = searchAlbums(cookie, keyword))
            else albumSongs(cookie, group.id)
    }
    return LyricResults(songs = songs.filter { it.id.isNotBlank() && !it.isLive }.distinctBy { it.key })
}

internal data class LyricPreview(val choice: LyricChoice, val parsed: ParsedLyrics)

internal suspend fun NativeProvider.previewLyrics(cookie: String, song: Song, prefs: LyricTextPrefs): LyricPreview {
    val raw = lyrics(cookie, song)
    return withContext(Dispatchers.Default) {
        val label = listOf(info.name, song.title, song.displayArtist, song.album).filter(String::isNotBlank).joinToString(" · ")
        val choice = LyricChoice(song.key, label, raw)
        require(Json.encodeToString(choice).toByteArray().size <= LocalLrc.MAX_BYTES)
        val parsed = LyricPipeline.prepare(raw, prefs)
        require(parsed.hasBody())
        LyricPreview(choice, parsed)
    }
}
