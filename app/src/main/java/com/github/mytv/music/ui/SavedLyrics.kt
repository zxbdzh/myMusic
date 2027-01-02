package com.github.mytv.music.ui

import androidx.room.withTransaction
import com.github.mytv.music.data.APPLE_CARD_KEY
import com.github.mytv.music.data.APPLE_PROVIDER
import com.github.mytv.music.data.AppDatabase
import com.github.mytv.music.data.DOWNLOAD_DONE
import com.github.mytv.music.data.DownloadRecord
import com.github.mytv.music.data.SavedSong
import com.github.mytv.music.data.SettingsStore
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.SyncAccountEntity
import com.github.mytv.music.data.cloud.netease.cookieValue
import com.github.mytv.music.data.favoriteCredentialFingerprint
import com.github.mytv.music.data.local.forStorage
import com.github.mytv.music.data.subsonic.SUBSONIC_PROVIDER_PREFIX
import com.github.mytv.music.data.subsonic.SubsonicAccount
import com.github.mytv.music.data.sync.WebDavSyncProvider
import com.github.mytv.music.data.webdav.WebDavAccountInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 独立分桶，不进歌曲喜欢、历史记录和云同步。只存账号摘要，不把凭据写进歌词。
private const val BUCKET = "lyric_lines"

internal class LyricAccounts(
    private val sync: SyncAccountEntity?,
    private val cookies: Map<String, String>,
    private val webDav: WebDavAccountInfo? = null,
) {
    fun owner(source: String): String {
        val library = when {
            sync == null -> emptyList()
            sync.provider == WebDavSyncProvider.ID -> listOf(sync.provider, webDav?.serverUrl.orEmpty(), webDav?.username.orEmpty(), sync.remoteId)
            else -> listOf(sync.provider, sync.accountLabel, sync.remoteId)
        }
        val raw = cookies[source].orEmpty()
        // 有账号标识时忽略令牌续期，取不到可靠标识才按完整凭据隔离。
        val fields = when (source) {
            "qq" -> listOf("qm_str_musicid", "wxuin", "uin", "euin")
            "netease" -> listOf("MUSIC_U")
            "bilibili" -> listOf("DedeUserID")
            "kugou" -> listOf("userid", "KugooID")
            else -> emptyList()
        }
        val id = fields.firstNotNullOfOrNull { field ->
            cookieValue(raw, field).takeUnless { it.isBlank() || it in listOf("0", "-1", "null") }?.let { "$field=$it" }
        }
        val server = if (source.startsWith(SUBSONIC_PROVIDER_PREFIX)) SubsonicAccount.decode(raw) else null
        val identity = when {
            server != null && !server.usesApiKey && server.username.isNotBlank() -> listOf(server.url, server.username)
            source == APPLE_PROVIDER -> listOf(raw, cookies[APPLE_CARD_KEY].orEmpty())
            id != null -> listOf("id", id)
            else -> listOf("session", raw)
        }
        return favoriteCredentialFingerprint(Json.encodeToString(library + identity))
    }
}

@Serializable
internal data class SavedLyric(
    val owner: String,
    val song: Song,
    val timeMs: Long,
    val text: String,
    val translation: String,
    val index: Int,
    val download: String? = null,
) {
    // 同一句副歌可能出现多次。无时间轴时只能按原文行号区分。
    val key get() = favoriteCredentialFingerprint(Json.encodeToString(listOf(
        owner, song.source, song.id, download.orEmpty(), if (timeMs < 0) "line$index" else "ms$timeMs", text,
    )))

    fun matches(query: String): Boolean =
        song.title.contains(query, true) || song.artist.contains(query, true) || song.displayArtist.contains(query, true)

    fun sameRecording(other: SavedLyric): Boolean =
        owner == other.owner && song.source == other.song.source && song.id == other.song.id && download == other.download

    fun position(offsetMs: Long): Long? {
        if (timeMs < 0) return null
        val at = (timeMs + offsetMs).coerceAtLeast(0)
        // 歌曲元数据向下取整到秒，最后一秒仍可能有合法句首。
        return at.takeIf { song.duration <= 0 || it < (song.duration + 1L) * 1000 }
    }
}

// 下载记录使用请求曲目的键，实际音频可能来自换源。校准、预取和重听都必须区分这两份录音。
internal fun Song.lyricRecording(download: String?): String =
    if (download == null) key else "download:$download:$key"

internal fun List<DownloadRecord>.lyricDownload(song: Song, path: String): String? {
    // 只认收藏当时那份文件，重下或路径冲突后拒绝套用旧时间。
    val record = singleOrNull { it.path == path && it.state == DOWNLOAD_DONE } ?: return null
    if (record.key != song.key) return null
    return favoriteCredentialFingerprint("$path\u0000${record.updatedAt}")
}

internal fun lyricSelection(
    song: Song, owner: String, original: List<LyricLine>, indices: List<Int>, download: String? = null,
): List<SavedLyric> {
    if (song.id.isBlank() || song.source.isBlank() || song.isLive) return emptyList()
    val stored = song.forStorage().let { it.copy(extra = it.extra.filterKeys { key -> !key.startsWith("drm_") }) }
    return indices.distinct().sorted().mapNotNull { index ->
        val line = original.getOrNull(index)?.takeIf { it.text.isNotBlank() } ?: return@mapNotNull null
        SavedLyric(owner, stored, line.timeMs, line.text, line.translation, index, download)
    }
}

internal class SavedLyrics(
    private val db: AppDatabase,
    settings: SettingsStore,
    private val webDav: StateFlow<WebDavAccountInfo?>,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val credentials = settings.lyricCredentials.distinctUntilChanged()
    val accounts = combine(db.sync().accounts(), credentials, webDav) { sync, cookies, dav ->
        LyricAccounts(sync.firstOrNull(), cookies, dav)
    }
    private val stored = db.dao().songs(BUCKET).map { rows ->
        rows.mapNotNull { row ->
            runCatching { json.decodeFromString<SavedLyric>(row.payload) }.getOrNull()?.takeIf { it.key == row.key }
        }
    }
    val entries = combine(stored, accounts) { lines, active ->
        val owners = mutableMapOf<String, String>()
        lines.filter { it.owner == owners.getOrPut(it.song.source) { active.owner(it.song.source) } }
    }.flowOn(Dispatchers.Default)

    suspend fun owner(source: String): String =
        LyricAccounts(db.sync().accountOnce(), credentials.first(), webDav.value).owner(source)

    suspend fun owns(line: SavedLyric): Boolean = owner(line.song.source) == line.owner

    suspend fun save(lines: List<SavedLyric>) {
        require(lines.isNotEmpty() && lines.all { it.sameRecording(lines.first()) })
        check(owns(lines.first()))
        db.withTransaction {
            val now = System.currentTimeMillis()
            lines.forEach { db.dao().save(SavedSong(it.key, BUCKET, json.encodeToString(it), now)) }
        }
    }

    suspend fun remove(line: SavedLyric) {
        check(owns(line))
        db.dao().remove(BUCKET, line.key)
    }
}
