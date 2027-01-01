package com.github.mytv.music.ui

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.mytv.music.data.PlaylistEntity
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.favoriteCredentialFingerprint
import com.github.mytv.music.data.native.NativeProvider
import com.github.mytv.music.data.native.playlistKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class Membership(val present: Boolean, val writable: Boolean?, val checkedAt: Long = System.currentTimeMillis())

internal fun Song.samePlaylistRecording(other: Song) = playlistKey == other.playlistKey

// 只有再次读到原状态、权限和会话均有效才发一次写请求。撤销只使用上次操作的精确版本。
internal suspend fun NativeProvider.editCheckedTracks(
    id: String, cookie: String, keys: Set<String>, removing: Boolean, undo: List<Song>?,
    resolve: suspend () -> Song?, current: suspend () -> Boolean,
): List<Song> {
    if (cookie.isBlank() || !info.playlistWrite) return emptyList()
    val exact = undo?.mapTo(hashSetOf()) { it.playlistKey } ?: keys
    val targets = if (removing) {
        playlistSongsForCheck(cookie, id).filter { it.source == info.id && it.playlistKey in exact }.distinctBy { it.playlistKey }
    } else {
        val adding = undo ?: listOf(resolve() ?: return emptyList())
        if (playlistContains(cookie, id, exact + adding.map { it.playlistKey }) != false) return emptyList()
        adding
    }
    if (targets.isEmpty() || targets.any { it.source != info.id || it.id.isBlank() }) return emptyList()
    if (playlistWritable(cookie, id) != true || !current()) return emptyList()
    if (removing) removePlaylistTracks(cookie, id, targets)
    else if (!addCheckedTracks(cookie, id, targets)) return emptyList()
    return targets
}

internal fun LocalPlaylistSummary.matches(current: PlaylistEntity?): Boolean = current != null &&
    current.deletedAt == null && current.id == id && current.createdAt == createdAt &&
    current.updatedAt == updatedAt && current.linkSyncedAt == linkSyncedAt &&
    current.linkId == linkId && current.linkProvider == linkProvider && current.name == name

// 歌曲等价键、账号和绑定版本任一变化都不能复用旧结论。磁盘上不保存歌名、账号或凭据。
internal fun scanKey(keys: Set<String>, accounts: Map<String, String>): String =
    favoriteCredentialFingerprint(Json.encodeToString(keys.sorted()) + Json.encodeToString(accounts.toSortedMap().toMap()))

internal fun LocalPlaylistSummary.scanStamp(): String = favoriteCredentialFingerprint(
    Json.encodeToString(listOf(id, linkProvider, linkId, createdAt.toString(), updatedAt.toString(), linkSyncedAt.toString())),
)

@Serializable
internal data class ScanProgress(
    val results: Map<String, Membership> = emptyMap(),
    val failed: Set<String> = emptySet(),
    val paused: Boolean = false,
    val retried: Boolean = false,
    val savedAt: Long = 0,
)

internal class PlaylistScan(
    val rows: List<LocalPlaylistSummary>,
    initial: ScanProgress = ScanProgress(),
    private val save: (ScanProgress) -> Unit = {},
) {
    private var state by mutableStateOf(initial)
    private var priority by mutableStateOf(emptyList<String>())
    val paused get() = state.paused
    val failures get() = state.failed.size
    val done get() = state.results.values.count { it.writable != null }
    val next get() = rows.firstOrNull { it.id == priority.firstOrNull() }
        ?: if (paused) null else rows.firstOrNull { result(it.id)?.writable == null && it.id !in state.failed }
    fun result(id: String) = state.results[id]
    fun failed(id: String) = id in state.failed

    val label: String get() = when {
        done == rows.size -> if (state.retried) "重试后已查完" else "已查完"
        next != null -> if (state.retried) "重试中" else "检查中"
        paused -> "已暂停"
        else -> "检查未完成"
    } + " $done/${rows.size}" + if (failures > 0) " · $failures 个失败" else ""

    private fun update(value: ScanProgress) {
        state = value
        save(value)
    }

    fun pause() {
        priority = emptyList()
        update(state.copy(paused = true))
    }

    fun resume() = update(state.copy(paused = false))

    fun retry() {
        // 暂停时只允许用户指定的失败项通过，不顺带检查其余待查项。
        if (paused) priority = state.failed.toList()
        update(state.copy(failed = emptySet(), retried = true))
    }

    // 暂停时允许只查点中的一项，不顺带恢复整队。
    fun prioritize(id: String) {
        if (result(id)?.writable != null || rows.none { it.id == id }) return
        priority = listOf(id) + (priority - id)
        if (failed(id)) update(state.copy(failed = state.failed - id, retried = true))
    }

    fun invalidate(id: String) {
        update(state.copy(results = state.results - id, failed = state.failed - id))
        prioritize(id)
    }

    suspend fun check(row: LocalPlaylistSummary, read: suspend () -> Membership) {
        if (row != next) return
        val answer = try {
            withTimeoutOrNull(45_000) { read() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        // 部分平台会吞掉取消异常。暂停、插队或换歌后，晚到的响应不能推进进度。
        currentCoroutineContext().ensureActive()
        if (row != next) return
        priority = priority - row.id
        val results = if (answer == null) state.results - row.id else state.results + (row.id to answer)
        update(state.copy(results = results, failed = if (answer?.writable == null) state.failed + row.id else state.failed))
    }
}

private val progressJson = Json { encodeDefaults = true }

internal fun loadPlaylistScan(prefs: SharedPreferences, key: String, rows: List<LocalPlaylistSummary>): PlaylistScan {
    val stamps = rows.associate { it.id to it.scanStamp() }
    val ids = stamps.entries.associate { it.value to it.key }
    val saved = prefs.getString(key, null)?.let { runCatching { Json.decodeFromString<ScanProgress>(it) }.getOrNull() }
    // 独立保留暂停与失败记录，后续进度不能给先前的查询结果续期。
    val now = System.currentTimeMillis()
    val fresh = saved?.results.orEmpty().filter { (stamp, result) -> stamp in ids && now - result.checkedAt in 0..900_000L }
    val initial = if (saved == null) ScanProgress() else saved.copy(
        retried = saved.retried && fresh.size == saved.results.size && now - saved.savedAt in 0..900_000L,
        results = fresh.mapKeys { ids.getValue(it.key) },
        failed = saved.failed.mapNotNullTo(mutableSetOf()) { ids[it] },
    )
    val all = prefs.all
    if (all.size >= 32 && key !in all) {
        val oldest = all.minByOrNull { (_, raw) ->
            runCatching { Json.decodeFromString<ScanProgress>(raw as String).savedAt }.getOrDefault(0L)
        }
        if (oldest != null) prefs.edit().remove(oldest.key).apply()
    }
    return PlaylistScan(rows, initial) { progress ->
        val record = progress.copy(
            results = progress.results.mapKeys { stamps.getValue(it.key) },
            failed = progress.failed.mapTo(mutableSetOf()) { stamps.getValue(it) },
            savedAt = System.currentTimeMillis(),
        )
        prefs.edit().putString(key, progressJson.encodeToString(record)).apply()
    }
}
