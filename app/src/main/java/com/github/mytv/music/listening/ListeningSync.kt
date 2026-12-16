package com.github.mytv.music.listening

import android.content.Context
import com.github.mytv.music.data.webdav.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID

internal data class ListeningSyncState(
    val enabled: Boolean = false,
    val busy: Boolean = false,
    val message: String = "",
    val lastSync: Long = 0,
    val conflicts: Map<String, List<Mark>> = emptyMap(),
)

internal class ListeningSync(
    context: Context,
    private val scope: CoroutineScope,
    private val history: ListeningHistory,
    private val accounts: WebDavAccountStore,
    private val playingBook: () -> String?,
) {
    private val prefs = context.getSharedPreferences("listening-sync", Context.MODE_PRIVATE)
    val state = MutableStateFlow(ListeningSyncState())
    val prompt = MutableStateFlow<String?>(null)
    private var task: Deferred<Boolean>? = null
    private var retry: Job? = null
    private var pending = false
    private var binding = ""
    private var profile = ""
    private var revision = -1
    private var marks = mutableMapOf<String, List<Mark>>()
    private var device = ""

    fun deviceName(id: String) = if (id == device) "这台设备" else "设备 ${id.take(6)}"
    private val enabledKey get() = "enabled.${history.account.value}"

    init {
        history.onSave = { point -> if (current()) record(point) }
        scope.launch {
            combine(accounts.revision, history.account) { rev, user -> rev to user }.collect {
                bind()
                if (current()) refresh()
            }
        }
    }

    private fun current() = state.value.enabled && history.account.value == profile && revision == accounts.revision.value

    // 地址变更必须重新授权。密码更新只重建连接，不丢掉此前的修订号。
    private fun bind(enable: Boolean = false) {
        task?.cancel()
        task = null
        retry?.cancel()
        prompt.value = null
        revision = accounts.revision.value
        profile = history.account.value
        val previous = prefs.getString(enabledKey, null)
        if (!enable && previous == null) {
            state.value = ListeningSyncState()
            return
        }
        val account = accounts.load()
        val location = account?.let {
            MessageDigest.getInstance("SHA-256").digest(it.locationKey().toByteArray()).joinToString("") { b -> "%02x".format(b) }
        }
        binding = "$profile.$location"
        if (account == null || !enable && previous != binding) {
            if (previous != null) prefs.edit().remove(enabledKey).apply()
            state.value = ListeningSyncState(message = if (previous != null) "WebDAV 位置已变更，请重新开启" else "")
            return
        }
        if (enable) prefs.edit().putString(enabledKey, binding).apply()
        device = prefs.getString("id.$binding", null) ?: UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString("id.$binding", it).apply()
        }
        marks = Json.decodeFromString(prefs.getString("marks.$binding", "{}") ?: "{}")
        state.value = ListeningSyncState(enabled = true, lastSync = prefs.getLong("last.$binding", 0))
        history.points.value.forEach { record(it, save = false) }
        persist()
    }

    fun enable(on: Boolean) {
        if (on && accounts.info.value == null) return
        if (!on) prefs.edit().remove(enabledKey).apply()
        bind(enable = on)
        if (on) refresh()
    }

    private fun persist() {
        prefs.edit().putString("marks.$binding", Json.encodeToString(marks.toMap())).apply()
        state.value = state.value.copy(conflicts = marks.filterValues { it.size > 1 })
    }

    private fun record(point: ListeningPoint, save: Boolean = true) {
        val song = point.chapter
        if (song.extra["profile"] != profile) return
        val old = marks[song.albumId].orEmpty()
        val head = old.firstOrNull()
        val mark = Mark(song.id.substringAfter('-'), point.positionMs, point.durationMs,
            song.extra["tone"] ?: "0", point.updated, device, emptyMap())
        if (head != null && mark.same(head) && mark.tone == head.tone) return
        // 冲突未选择时继续收听只更新原分支，不能顺手确认其他设备的进度。
        val next = mark.revise(device, old.take(1))
        if (!next.valid()) return
        marks[song.albumId] = mergeMarks(listOf(next) + old.drop(1))
        if (save) persist()
    }

    fun choose(book: String, selected: Mark): Boolean {
        val options = marks[book] ?: return false
        if (!current() || selected !in options || options.size < 2) return false
        val mark = selected.copy(updated = System.currentTimeMillis()).revise(device, options)
        marks[book] = listOf(mark)
        history.receive(book, mark)
        prompt.value = null
        persist()
        refresh(again = true)
        return true
    }

    private fun merge(files: List<ProgressFile>) {
        val incoming = files.flatMap { it.books.entries }.groupBy({ it.key }, { it.value })
        for ((book, remote) in incoming) {
            val old = marks[book].orEmpty()
            val heads = mergeMarks(old + remote)
            if (old == heads) continue
            // 播放中的本地位置尚未提交，不能把新消息当成已听过的起点。
            if (book == playingBook() && old.firstOrNull() != heads.first()) continue
            marks[book] = heads
            if (old.firstOrNull() != heads.first()) history.receive(book, heads.first())
        }
        persist()
    }

    fun refresh(again: Boolean = false): Deferred<Boolean>? {
        if (!current()) return null
        task?.takeIf { it.isActive }?.let {
            if (again) pending = true
            return it
        }
        retry?.cancel()
        return scope.async {
            state.value = state.value.copy(busy = true, message = "")
            val account = accounts.load()
            try {
                val folder = ProgressFolder(WebDavClient(checkNotNull(account)), profile)
                do {
                    pending = false
                    val files = withContext(Dispatchers.IO) { folder.read() }
                    if (!current()) return@async false
                    merge(files)
                    val own = marks.mapNotNull { (book, list) ->
                        list.find { it.device == device }?.let { book to it }
                    }.toMap()
                    val previous = files.find { it.device == device }
                    if (own.isNotEmpty() && own != previous?.books) {
                        val file = ProgressFile(device, own)
                        withContext(Dispatchers.IO) { folder.write(file) }
                    }
                    if (!current()) return@async false
                } while (pending)
                val now = System.currentTimeMillis()
                prefs.edit().putLong("last.$binding", now).apply()
                state.value = state.value.copy(busy = false, lastSync = now)
                true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val reason = if (e is WebDavException) WebDavMessages.describe(e, account) else "进度文件或连接异常，请重试"
                state.value = state.value.copy(busy = false, message = reason)
                retry = scope.launch { delay(60_000); if (current()) refresh() }
                false
            }
        }.also { task = it }
    }

    suspend fun beforeResume(book: String, notify: (String) -> Unit): Boolean {
        val job = refresh() ?: return true
        if (withTimeoutOrNull(2000) { job.await() } != true) notify("暂用本机进度，联网后再同步")
        if (book !in state.value.conflicts) return true
        prompt.value = book
        return false
    }
}
