package com.github.mytv.music.ui.poster

import com.github.mytv.music.aggregate.NormalizedTrack
import com.github.mytv.music.aggregate.TrackNormalizer
import com.github.mytv.music.aggregate.VersionKind
import com.github.mytv.music.data.Song
import kotlin.math.abs

/**
 * 墙上铺哪些歌、按什么次序：返回显示序列，第 k 位坐队列里的第 [Int] 首。
 *
 * 关着“隐藏重复录音”时就是队列本身（位置和下标一一对应）。开着时把重录去掉，位置跟着压缩——
 * 所以墙上的格子仍是真实队列下标，点按、展开、播放、移出都照旧引用真实条目，真实队列一个字都不改；
 * 关掉开关，序列回到原样，被藏起来的那些格子自己回来。
 *
 * [playing] 是正在播放的那首的队列下标：它必须留在墙上（镜头要跟得到），哪怕它本身被判成重复。
 */
internal fun wallOrder(songs: List<Song>, hideDuplicates: Boolean, playing: Int = -1): List<Int> {
    if (!hideDuplicates) return songs.indices.toList()
    // 按 titleKey 分桶：只有同名的才可能重复，避免每首跟整条队列比一遍
    val buckets = HashMap<String, MutableList<NormalizedTrack>>()
    val out = ArrayList<Int>(songs.size)
    songs.forEachIndexed { index, song ->
        val normalized = TrackNormalizer.normalize(song)
        if (normalized.titleKey.isNotBlank()) {
            val same = buckets.getOrPut(normalized.titleKey) { mutableListOf() }
            if (index != playing && same.any { sameRecordingOnWall(it, normalized) }) return@forEachIndexed
            same += normalized
        }
        out += index
    }
    return out
}

/**
 * 墙上算不算“同一首的重录”：同名、同歌手、都是录音室版、时长差不超过 5 秒。
 *
 * 和聚合用的 [com.github.mytv.music.aggregate.TrackMatcher.sameRecording] 差一条：这里同源也算重复——
 * 墙要去掉的是“同一首歌在队列里出现好几次”，来源相同也一样。版本标记（live / remix / 伴奏…）不同的不合并，
 * 时长不可靠（缺失、苹果的试听片段）的也不合并，宁可多显示一张，也不把不同的录音藏掉。
 */
internal fun sameRecordingOnWall(a: NormalizedTrack, b: NormalizedTrack): Boolean {
    if (a.titleKey.isBlank() || a.titleKey != b.titleKey) return false
    if (a.version != VersionKind.Studio || b.version != VersionKind.Studio) return false
    if (a.artistKeys.isEmpty() || b.artistKeys.isEmpty()) return false
    if (a.artistKeys.toSet() != b.artistKeys.toSet()) return false
    return a.durationReliable && b.durationReliable && abs(a.durationSec - b.durationSec) <= 5
}
