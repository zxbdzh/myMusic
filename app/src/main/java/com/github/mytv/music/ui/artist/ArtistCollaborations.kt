package com.github.mytv.music.ui.artist

import com.github.mytv.music.data.ArtistCredit
import com.github.mytv.music.data.Song

internal data class Collaborator(val key: String, val credit: ArtistCredit, val songs: List<Song>)

internal data class Collaborations(val people: List<Collaborator>, val hasCredits: Boolean)

/** 按曲库、热门中作品首次出现的顺序播放，同一首的不同响应可以互补署名。 */
internal fun ArtistUiState.collaborations(): Collaborations {
    val works = linkedMapOf<String, MutableList<Pair<ArtistCredit, Song>>>()
    val self = displayName.trim()
    for (song in songs.asSequence() + hotSongs.asSequence()) {
        if (source.isBlank() || song.source != source || song.id.isBlank() || song.id == "0") continue
        val credits = (song.artistCredits ?: splitArtistNames(song.artist).map { ArtistCredit(it) })
            .mapNotNull { credit ->
                val name = credit.name.trim()
                if (name.isEmpty() || name.lowercase() in unknownArtists) return@mapNotNull null
                ArtistCredit(name, credit.id.trim().takeUnless { it == "0" || it == "-1" }.orEmpty())
            }
        // 有 ID 就必须相符，不能用同名覆盖冲突的 ID。
        val guests = credits.filterNot { if (it.id.isNotBlank()) it.id == id else it.name.equals(self, true) }
        if (guests.size == credits.size) continue
        // 即使这份只署了本人，也先占住原曲序。每位合作者沿用实际署名的歌曲记录。
        val work = works.getOrPut(song.key) { mutableListOf() }
        for (guest in guests) work.add(guest to song)
    }
    val groups = linkedMapOf<String, Pair<ArtistCredit, MutableList<Song>>>()
    for (work in works.values) {
        // 文本拆出的乐队成员片段不能再算个人，未被结构化署名覆盖的名字仍然保留。
        val covered = if (work.any { it.second.artistCredits == null }) {
            work.filter { it.second.artistCredits != null }.flatMapTo(mutableSetOf()) { splitArtistNames(it.first.name) }
        } else emptySet()
        for ((credit, song) in work) {
            if (song.artistCredits == null && credit.name in covered) continue
            // 无 ID 的署名只属于这首歌，不能跨作品按人名归并。
            val key = if (credit.id.isNotBlank()) "id:${credit.id}" else "song:${song.key.length}:${song.key}:${credit.name}"
            val tracks = groups.getOrPut(key) { credit to mutableListOf() }.second
            // 同一作品的署名连续处理，只需检查该音乐人最后一首。
            if (tracks.lastOrNull()?.key != song.key) tracks.add(song)
        }
    }
    return Collaborations(
        groups.map { (key, group) -> Collaborator(key, group.first, group.second) }
            .sortedByDescending { it.songs.size },
        hasCredits = works.isNotEmpty(),
    )
}

internal val unknownArtists = setOf("未知", "未知歌手", "群星", "佚名", "various artists", "unknown", "unknown artist")
