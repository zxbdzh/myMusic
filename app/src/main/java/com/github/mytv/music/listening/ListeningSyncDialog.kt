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
import com.github.mytv.music.ui.components.AppAlertDialog
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun stamp(at: Long) = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(at))

// 只为当前可见的书补名称，离线时仍能显示章节编号。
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
    AppAlertDialog(onDismissRequest = close, title = { Text("听书进度同步") },
        confirmButton = { TextButton(close, Modifier.tvFocusRing()) { Text("关闭") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val account = sync.webDav
                if (account == null) {
                    Text("先连接 WebDAV，听书和音乐库可以共用同一账号。")
                    Button({ close(); connect() }, Modifier.tvFocusRing()) { Text("连接 WebDAV") }
                } else {
                    Text("${account.hostLabel} / ${account.directory}", style = MaterialTheme.typography.bodySmall)
                    Text(if (history.signedIn) "同一账号共享章节进度和上次手动选择的倍速。" else "同目录中开启同步的游客将共享收听记录和手动选择的倍速。")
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
                    if (state.marks.isNotEmpty()) {
                        Text("最近进度", style = MaterialTheme.typography.titleMedium)
                        state.marks.take(10).forEach { (book, mark) -> RecentProgress(model, book, mark) }
                    }
                }
            }
        })
}

@Composable
private fun RecentProgress(model: MusicViewModel, book: String, mark: Mark) {
    val detail = bookLabels(model, book, true)
    val bookName = detail?.optString("name")?.takeIf { it.isNotBlank() }
        ?: model.listeningHistory.point(book)?.chapter?.artist ?: book
    val chapter = detail?.chapterTitle(mark.chapter) ?: mark.chapter
    TextButton({ model.playBook(book) }, Modifier.fillMaxWidth().tvFocusRing()) {
        Text("$bookName · $chapter\n${model.listeningSync.deviceName(mark.device)} · ${stamp(mark.updated)}", Modifier.weight(1f))
    }
}
