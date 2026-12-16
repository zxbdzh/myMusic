package com.github.mytv.music.listening

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.mytv.music.ui.MusicViewModel
import com.github.mytv.music.ui.components.tvFocusRing
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun stamp(at: Long) = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(at))

// 只为当前可见的书补名称，离线时仍能按编号选择。
@Composable
internal fun bookLabels(model: MusicViewModel, book: String, needed: Boolean): JSONObject? {
    if (!needed) return null
    return produceState<JSONObject?>(null, book) {
        value = try { model.fanqie.call("detail", "id" to book) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }.value
}

internal fun JSONObject.chapterTitle(id: String) = objects("chapters").find { it.optString("id") == id }?.optString("name")

@Composable
internal fun ListeningSyncDialog(model: MusicViewModel, connect: () -> Unit, close: () -> Unit) {
    val engine = model.listeningSync
    val state by engine.state.collectAsState()
    val sync by model.syncState.collectAsState()
    val history = model.listeningHistory
    AlertDialog(onDismissRequest = close, title = { Text("听书进度同步") },
        confirmButton = { TextButton(close, Modifier.tvFocusRing()) { Text("关闭") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val account = sync.webDav
                if (account == null) {
                    Text("先连接 WebDAV，听书和音乐库可以共用同一账号。")
                    Button({ close(); connect() }, Modifier.tvFocusRing()) { Text("连接 WebDAV") }
                } else {
                    Text("${account.hostLabel} / ${account.directory}", style = MaterialTheme.typography.bodySmall)
                    Text(if (history.signedIn) "只与同一账号共享进度" else "同目录中开启同步的游客将共享收听记录。")
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(history.name.ifBlank { "游客空间" }, Modifier.weight(1f))
                        Switch(state.enabled, engine::enable, Modifier.tvFocusRing())
                    }
                    if (state.enabled) {
                        if (state.lastSync != 0L) Text("上次同步 ${stamp(state.lastSync)}")
                        TextButton({ engine.refresh() }, Modifier.tvFocusRing(), enabled = !state.busy) {
                            Text(if (state.busy) "正在同步…" else "立即同步")
                        }
                    }
                    if (state.message.isNotBlank()) Text(state.message, color = MaterialTheme.colorScheme.error)
                    for ((book, choices) in state.conflicts) {
                        Choices(model, book, choices) { engine.choose(book, it) }
                    }
                }
            }
        })
}

@Composable
internal fun ListeningConflictDialog(model: MusicViewModel) {
    val engine = model.listeningSync
    val book by engine.prompt.collectAsState()
    val id = book ?: return
    val state by engine.state.collectAsState()
    val choices = state.conflicts[id] ?: return
    val cancel = { engine.prompt.value = null }
    AlertDialog(onDismissRequest = cancel, title = { Text("从哪里继续收听？") },
        confirmButton = { TextButton(cancel, Modifier.tvFocusRing()) { Text("稍后选择") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Choices(model, id, choices) {
                    engine.choose(id, it)
                    model.playBook(id)
                }
            }
        })
}

@Composable
private fun Choices(model: MusicViewModel, book: String, choices: List<Mark>, onPick: (Mark) -> Unit) {
    val detail = bookLabels(model, book, true)
    Text(detail?.optString("name") ?: model.listeningHistory.point(book)?.chapter?.artist ?: book,
        style = MaterialTheme.typography.titleMedium)
    for (mark in choices) {
        val chapter = detail?.chapterTitle(mark.chapter) ?: mark.chapter
        TextButton({ onPick(mark) }, Modifier.fillMaxWidth().tvFocusRing()) {
            Text("$chapter · ${clock(mark.positionMs)}\n${model.listeningSync.deviceName(mark.device)} · ${stamp(mark.updated)}", Modifier.weight(1f))
        }
    }
}
