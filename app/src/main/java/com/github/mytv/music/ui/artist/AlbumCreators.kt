package com.github.mytv.music.ui.artist

import com.github.mytv.music.data.ArtistCredit
import com.github.mytv.music.data.Song

internal data class AlbumCreator(val name: String, val id: String, val works: Map<Int, Set<String>>)

private val roles = mapOf(
    "演唱" to "演唱", "vocals" to "演唱", "歌手" to "演唱",
    "作词" to "作词", "作詞" to "作词", "词" to "作词", "lyrics" to "作词", "lyricist" to "作词",
    "作曲" to "作曲", "曲" to "作曲", "composer" to "作曲",
    "编曲" to "编曲", "編曲" to "编曲", "arranger" to "编曲",
    "制作人" to "制作", "製作人" to "制作", "制作" to "制作", "producer" to "制作",
)
private val timeTag = Regex("""^(?:\[\d+:\d+(?:[.:]\d+)?]\s*)+""")
private val signature = Regex("""^([^:：]{1,16})[:：]\s*([^:：]{1,200})$""")

internal fun creditLines(raw: String): List<Pair<String, String>> = buildList {
    for (line in raw.lineSequence()) {
        val match = signature.matchEntire(line.trim().replaceFirst(timeTag, "")) ?: continue
        val role = roles[match.groupValues[1].trim().lowercase()] ?: continue
        for (name in splitArtistNames(match.groupValues[2])) add(role to name)
    }
}

internal fun albumCreators(songs: List<Song>, credits: Map<String, List<Pair<String, String>>>): List<AlbumCreator> {
    data class Identity(val source: String, val id: String, val track: Int, val fallback: String)
    val works = linkedMapOf<Identity, MutableMap<Int, MutableSet<String>>>()
    val names = mutableMapOf<Identity, String>()
    songs.forEachIndexed { index, song ->
        val performers = (song.artistCredits ?: splitArtistNames(song.artist).map { ArtistCredit(it) }).map {
            ArtistCredit(it.name.trim(), it.id.trim().takeUnless { id -> id == "0" || id == "-1" }.orEmpty())
        }.distinct()
        fun add(role: String, name: String, id: String = "") {
            if (name.isBlank() || name.lowercase() in unknownArtists || name in listOf("-", "暂无", "不详", "未知作者")) return
            // 无 ID 时只在当前曲目内归并。同名有多个 ID 时，文字署名不归给其中任一个人。
            val key = if (id.isNotEmpty()) Identity(song.source, id, -1, "") else Identity(song.source, "", index, name)
            names.putIfAbsent(key, name)
            works.getOrPut(key) { linkedMapOf() }.getOrPut(index) { linkedSetOf() }.add(role)
        }
        performers.forEach { add("演唱", it.name, it.id) }
        fun addText(role: String, name: String) {
            val artist = performers.singleOrNull { it.name == name }
            add(role, name, artist?.id.orEmpty())
        }
        song.extra["composer"]?.let { value -> splitArtistNames(value).forEach { addText("作曲", it) } }
        if (song.id.isNotBlank()) credits[song.key].orEmpty().forEach { (role, name) -> addText(role, name) }
    }
    return works.map { (key, tracks) -> AlbumCreator(names.getValue(key), key.id, tracks) }
}
