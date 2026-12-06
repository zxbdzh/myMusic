package com.github.mytv.music.data.share

import com.github.mytv.music.data.Song
import com.github.mytv.music.data.ShareCardStyle
import com.github.mytv.music.data.native.AudioQuality

/** 涉分享的歌词行：只保留排版、裁剪和逐字时间需要的内容。 */
data class ShareLyricSource(
    val text: String,
    val atMs: Long,
    val translation: String = "",
    /** 来源给出的真实逐字时间；没有同步时间戳时为空，不能拿估算值冒充。 */
    val words: List<ShareLyricWord> = emptyList(),
)

/**
 * 一次在线分享的全部输入。
 *
 * 它同时是「同一份内容」的身份依据：卡片样式、选句、片段、音质、默认页任何一项变了，
 * 服务端看到的就是另一份快照，不能复用旧链接，界面也不能显示旧链接的「可收听」。
 *
 * [serverUrl] 只参与本地身份键（[contentKey]），不进服务端元数据：同一首歌在两台自建服务上
 * 是不同的分享，本地状态不能互相顶掉。
 */
data class SharePublishDraft(
    val song: Song,
    val style: ShareCardStyle,
    val quality: AudioQuality,
    val lines: List<ShareLyricSource>,
    val selectedIndexes: Set<Int>,
    val durationMs: Long,
    val mode: ShareMode,
    val clip: ShareClipRange? = null,
    val cardSquare: Boolean = false,
    val defaultView: ShareDefaultView = ShareDefaultView.Lyrics,
    /** 当前分享服务的地址（只用于本地身份键，会先规范化成 origin）。 */
    val serverUrl: String = "",
) {
    /**
     * 内容身份键。刻意**不含封面哈希**：封面是异步取的，界面在封面回来之前就要能绑定到
     * 这次发布的状态；同一首歌换封面属于极少数情况，重发一次不会误导用户。
     *
     * 含服务 origin：换地址后旧服务器的「可收听」不能当成新服务器上同一份内容的结果。
     *
     * 快照不合法（例如直播没有时长）时不能在这里抛异常：分享页在组合期就要读这个键，
     * 抛出去会直接崩界面。返回一个稳定的兜底键，真正发布时再由状态机报出原因。
     */
    fun contentKey(): String {
        val origin = normalizeShareServerUrl(serverUrl).orEmpty()
        return runCatching { buildShareMetadata(this).contentKey(origin) }
            .getOrElse {
                val raw = listOf(
                    origin, song.source, song.id, song.title, song.artist, durationMs, quality, style,
                    mode, clip, cardSquare, defaultView, selectedIndexes.sorted(),
                    lines.joinToString("\u0001") { "${it.text}\u0000${it.atMs}\u0000${it.translation}" },
                ).joinToString("\u0002")
                sha256Hex(raw)
            }
    }
}

private fun sha256Hex(text: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/**
 * 把一次分享的输入拼成服务端快照。
 *
 * 两条硬规则（服务端会 400，必须在这里拦住）：
 * - 整曲模式不能携带片段字段，片段模式必须有有效范围；
 * - 选句下标必须落在歌词范围内——它和卡片上的行号不是同一套，越界说明调用方传错了。
 *
 * 每句的结束时间取下一句起点，最后一句取歌曲长度：应用内的歌词只有行起点，
 * 没有来源级的结束时间，不能把它当成精准裁剪点，但作为展示区间够用。
 */
internal fun buildShareMetadata(
    song: Song,
    style: ShareCardStyle,
    quality: AudioQuality,
    lines: List<ShareLyricSource>,
    selectedIndexes: Set<Int>,
    durationMs: Long,
    mode: ShareMode,
    clip: ShareClipRange? = null,
    cardSquare: Boolean = false,
    coverHash: String? = null,
    defaultView: ShareDefaultView = ShareDefaultView.Lyrics,
): ShareMetadata {
    require(durationMs > 0L) { "分享快照需要歌曲长度" }
    require(selectedIndexes.all { it in lines.indices }) { "选句下标越界：$selectedIndexes" }
    if (mode == ShareMode.Clip) {
        require(clip != null && clip.endMs > clip.startMs) { "片段模式需要有效的片段范围" }
    }

    val lyrics = lines.mapIndexed { index, line ->
        // 平台给的行时间是相对这首歌的；个别来源会比歌曲长度多出几百毫秒。
        // 服务端要求 atMs < endMs ≤ durationMs，这里先夹进合法区间，否则整条快照会被 400。
        val atMs = line.atMs.coerceIn(0L, (durationMs - 1L).coerceAtLeast(0L))
        val nextAt = lines.getOrNull(index + 1)?.atMs?.coerceAtMost(durationMs)
        val endMs = nextAt?.takeIf { it > atMs } ?: durationMs
        val words = line.words
            .asSequence()
            // 服务端逐项校验逐字时间：越界、倒序、空文本会让整条快照被拒
            .filter { it.text.isNotBlank() && it.endMs > it.startMs }
            .sortedBy { it.startMs }
            .map {
                ShareLyricWord(
                    text = it.text,
                    startMs = it.startMs.coerceIn(atMs, endMs),
                    endMs = it.endMs.coerceIn(atMs, endMs),
                )
            }
            .filter { it.endMs > it.startMs }
            .toList()
            .takeIf { it.isNotEmpty() }
        ShareLyricLine(
            text = line.text,
            atMs = atMs,
            endMs = endMs,
            // 空串会被服务端当成一格空翻译，没有就完全不发这个字段
            translation = line.translation.takeIf { it.isNotBlank() },
            words = words,
            // 真实逐字时间的最后一下就是这一句实际唱完的位置；没有逐字时间就不发
            stageEndMs = words?.lastOrNull()?.endMs,
        )
    }

    return ShareMetadata(
        title = song.title,
        artists = song.artist,
        sourceId = song.source,
        trackId = song.id,
        quality = quality.shareQuality(),
        template = style.serviceTemplate,
        cardSquare = cardSquare,
        mode = mode,
        durationMs = durationMs,
        lyrics = lyrics,
        selectedLineIndexes = selectedIndexes.sorted(),
        clipStartMs = clip?.takeIf { mode == ShareMode.Clip }?.startMs,
        clipEndMs = clip?.takeIf { mode == ShareMode.Clip }?.endMs,
        // 空链接不是合法 URL，带账号标记的链接服务端也会 400；本地歌/坏链接就完全不带这个字段
        sourceUrl = safeShareSourceUrl(song.link),
        coverHash = coverHash,
        defaultView = defaultView.wire,
    )
}

/**
 * 原曲页面链接要能直接给接收者打开。服务端拒绝非 http(s)、带 userinfo 或含 `@` 的地址；
 * 本地歌、`file://`、带登录态标记的链接宁可不发，也不能让整条分享被判 invalid_metadata。
 */
internal fun safeShareSourceUrl(raw: String): String? {
    val text = raw.trim()
    if (!text.startsWith("http://") && !text.startsWith("https://")) return null
    if ('@' in text || text.length > 2048) return null
    return text
}

/** 从草稿建快照，避免调用方漏字段导致请求快照和界面身份键不一致。 */
internal fun buildShareMetadata(draft: SharePublishDraft, coverHash: String? = null): ShareMetadata =
    buildShareMetadata(
        song = draft.song,
        style = draft.style,
        quality = draft.quality,
        lines = draft.lines,
        selectedIndexes = draft.selectedIndexes,
        durationMs = draft.durationMs,
        mode = draft.mode,
        clip = draft.clip,
        cardSquare = draft.cardSquare,
        coverHash = coverHash,
        defaultView = draft.defaultView,
    )

/**
 * 服务端「同一份快照」的判定依据。封面哈希不参与：它只决定封面有没有换过，
 * 不改变听歌页的主要内容，也避免界面在封面还没取回来时对不上正在发布的任务。
 *
 * [origin] 只加在本地身份键上（同一份快照在两台服务上是两份分享），
 * 不改变发给服务端的请求内容。
 */
internal fun ShareMetadata.contentKey(origin: String = ""): String {
    val payload = if (origin.isBlank()) shareJson.encodeToString(copy(coverHash = null)) else origin + "\u0003" +
        shareJson.encodeToString(copy(coverHash = null))
    return java.security.MessageDigest.getInstance("SHA-256")
        .digest(payload.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
