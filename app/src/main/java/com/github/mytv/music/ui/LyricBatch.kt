package com.github.mytv.music.ui

import androidx.room.withTransaction
import com.github.mytv.music.data.AppDatabase
import com.github.mytv.music.data.SavedSong
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.local.LocalLrc
import com.github.mytv.music.listening.isChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MATCHED = "matched_lyrics"
internal enum class MatchState(val label: String) {
    Pending("待核对"), Matched("已匹配"), Manual("手动选择"), Instrumental("纯音乐")
}

internal data class MatchTarget(val song: Song, val recording: String, val owner: String) {
    val key get() = "$owner:$recording"
}

internal fun batchTargets(queue: List<Song>, owner: (String) -> String, download: (Song) -> String?) =
    queue.asSequence().filter { !it.isLive && !it.isChapter && it.id.isNotBlank() && it.source.isNotBlank() }
        .mapNotNull { song ->
            val file = download(song)
            if (file == "") null else MatchTarget(song, song.lyricRecording(file), owner(song.source))
        }.distinctBy { it.key }.toList()

internal class LyricBatch(
    private val db: AppDatabase,
    private val valid: suspend (MatchTarget) -> Boolean,
    private val fetch: suspend (Song) -> String,
) {
    private val dao = db.dao()
    suspend fun cached(target: MatchTarget) = dao.savedSong(MATCHED, target.key)?.payload

    suspend fun status(target: MatchTarget): MatchState = when (dao.lyricChoice(target.song)) {
        LyricChoice.Instrumental -> MatchState.Instrumental
        null -> if (cached(target) == null) MatchState.Pending else MatchState.Matched
        else -> MatchState.Manual
    }

    // 只补空缺，成功项单独提交。中途取消后，未处理项仍可继续。
    suspend fun fill(target: MatchTarget): MatchState {
        requireCurrent(target)
        val before = status(target)
        if (before != MatchState.Pending) return before
        val raw = fetch(target.song)
        requireCurrent(target)
        if (raw.toByteArray().size > LocalLrc.MAX_BYTES || confirmedLyrics(null, false) { raw } == null) {
            return MatchState.Pending
        }
        return db.withTransaction {
            requireCurrent(target)
            val now = status(target)
            if (now != MatchState.Pending) return@withTransaction now
            dao.save(SavedSong(target.key, MATCHED, raw, System.currentTimeMillis()))
            requireCurrent(target)
            MatchState.Matched
        }
    }

    private suspend fun requireCurrent(target: MatchTarget) {
        currentCoroutineContext().ensureActive()
        if (!valid(target)) throw CancellationException("账号或录音已变更")
    }
}
