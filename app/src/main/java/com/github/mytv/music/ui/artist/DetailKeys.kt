package com.github.mytv.music.ui.artist

import com.github.mytv.music.aggregate.TrackNormalizer
import com.github.mytv.music.data.AlbumSummary
import com.github.mytv.music.data.Playlist
import com.github.mytv.music.ui.CollectionKind
import java.net.URI

/** 详情页缓存最多留几页：够一条正常的返回栈用，太早的页被挤掉后返回时按 key 重新加载。 */
internal const val MAX_COLLECTION_PAGES = 16

/** 详情页 key：`类型|平台|id`。进路由前要 Uri.encode（id 里可能有 / 和 :）。 */
internal fun collectionKey(kind: CollectionKind, source: String, id: String) = "${kind.name}|$source|$id"

/** 拆 key：(类型, 平台, id)；认不出来返回 null。按名字找的专辑（`name:` 开头的 id）没有平台 id，不能直接重载。 */
internal fun parseCollectionKey(key: String): Triple<CollectionKind, String, String>? {
    val parts = key.split('|', limit = 3)
    if (parts.size != 3) return null
    val kind = CollectionKind.entries.find { it.name == parts[0] } ?: return null
    if (parts[1].isBlank() || parts[2].isBlank() || parts[2].startsWith("name:")) return null
    return Triple(kind, parts[1], parts[2])
}

/** 部分平台只有列表带歌手和专辑链接，详情回来后仍要保留，供分享图使用。 */
internal fun AlbumSummary.hasHeaderInfo(): Boolean =
    artist.isNotBlank() || link.isNotBlank() || publishTime.isNotBlank() || company.isNotBlank() ||
        type.isNotBlank() || description.isNotBlank() || artistId.isNotBlank()

// 只认专辑自己的网页地址，不能用单曲链接、封面 URL 或带登录凭据的地址代替。
internal fun albumShareLink(raw: String): String? = raw.trim().takeIf { link ->
    val uri = runCatching { URI(link) }.getOrNull() ?: return@takeIf false
    (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
        !uri.host.isNullOrBlank() && uri.userInfo == null
}

/** 专辑详情回来后和打开时带的头部合并：详情里有的用详情的，没有的保留原来的（歌手专辑列表里的类型等）。 */
internal fun mergeAlbumHeader(seed: AlbumSummary?, detail: AlbumSummary): AlbumSummary {
    if (seed == null) return detail
    return detail.copy(
        id = detail.id.ifBlank { seed.id },
        name = detail.name.ifBlank { seed.name },
        cover = detail.cover.ifBlank { seed.cover },
        artist = detail.artist.ifBlank { seed.artist },
        artistId = detail.artistId.ifBlank { seed.artistId },
        publishTime = detail.publishTime.ifBlank { seed.publishTime },
        type = detail.type.ifBlank { seed.type },
        trackCount = detail.trackCount.takeIf { it > 0 } ?: seed.trackCount,
        company = detail.company.ifBlank { seed.company },
        description = detail.description.ifBlank { seed.description },
        // 详情有时只返回应用内跳转地址，不能覆盖列表里可扫码的网页链接。
        link = albumShareLink(detail.link) ?: albumShareLink(seed.link) ?: detail.link.ifBlank { seed.link },
    )
}

/**
 * 从专辑搜索结果里挑名字对得上的那张：专辑名规整后相同且歌手也对得上的最好，其次只有专辑名相同的，
 * 再次是名字互相包含的。都对不上返回 null——专辑搜错了比找不到更糟（会把别人的歌放出来）。
 */
internal fun pickAlbum(name: String, artist: String, candidates: List<Playlist>): Playlist? {
    val target = TrackNormalizer.keyOf(name)
    if (target.isEmpty() || candidates.isEmpty()) return null
    val artists = splitArtistNames(artist).map(TrackNormalizer::keyOf).filter { it.isNotEmpty() }
    fun artistMatches(item: Playlist): Boolean {
        if (artists.isEmpty()) return true
        val names = splitArtistNames(item.creator).map(TrackNormalizer::keyOf)
        return names.any { it in artists }
    }
    val sameName = candidates.filter { TrackNormalizer.keyOf(it.name) == target }
    return sameName.firstOrNull(::artistMatches)
        ?: sameName.firstOrNull()
        ?: candidates.firstOrNull {
            val key = TrackNormalizer.keyOf(it.name)
            key.isNotEmpty() && (key.contains(target) || target.contains(key)) && artistMatches(it)
        }
}
