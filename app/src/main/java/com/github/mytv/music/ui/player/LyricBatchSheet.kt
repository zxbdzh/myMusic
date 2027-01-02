package com.github.mytv.music.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import com.github.mytv.music.ui.components.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.mytv.music.data.Song
import com.github.mytv.music.ui.*
import com.github.mytv.music.ui.components.AdaptiveSheet
import com.github.mytv.music.ui.components.Button
import com.github.mytv.music.ui.components.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun LyricBatchSheet(queue: List<Song>, model: MusicViewModel, close: () -> Unit) {
    val accounts by model.savedLyrics.accounts.collectAsState(initial = null)
    val targets = remember(queue, accounts) {
        accounts?.let { batchTargets(queue, it::owner, model::lyricDownload) }
    }
    AdaptiveSheet(close, "批量补全歌词", "播放队列 · 按录音去重，手动选择和纯音乐会跳过") {
        if (targets == null) Text("正在读取账号…") else key(targets) {
            BatchPreview(targets, model.lyricBatch)
        }
    }
}

@Composable
internal fun ColumnScope.BatchPreview(targets: List<MatchTarget>, batch: LyricBatch) {
    val states = remember { mutableStateMapOf<String, MatchState>() }
    val chosen = remember { mutableStateMapOf<String, Boolean>() }
    val errors = remember { mutableStateMapOf<String, String>() }
    var filter by remember { mutableStateOf(MatchState.Pending) }
    var notice by remember { mutableStateOf("正在核对 ${targets.size} 首…") }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(targets) {
        for (t in targets) {
            states[t.key] = try { batch.status(t) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { errors[t.key] = "读取失败"; MatchState.Pending }
        }
        notice = "预览共 ${targets.size} 首 · 勾选待核对的歌曲"
    }
    val ready = states.size == targets.size && job == null
    fun start(rows: List<MatchTarget>) {
        if (!ready || rows.isEmpty()) return
        job = scope.launch {
            var successful = 0
            try {
                rows.forEachIndexed { index, row ->
                    notice = "正在补全 ${index + 1} / ${rows.size} · ${row.song.title}"
                    val k = row.key
                    errors.remove(k)
                    try {
                        val next = batch.fill(row)
                        states[k] = next
                        if (next == MatchState.Pending) errors[k] = "未找到歌词" else {
                            chosen.remove(k)
                            if (next == MatchState.Matched) successful++
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { errors[k] = "获取失败" }
                }
                notice = "已匹配 $successful 首 · 失败 ${rows.count { it.key in errors }} 首"
            } catch (e: CancellationException) {
                notice = "已停止 · 已匹配 $successful 首"
                throw e
            } finally { job = null }
        }
    }
    val padding = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    LazyRow(padding, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(MatchState.entries) { item ->
            FilterChip(filter == item, { filter = item }, label = { Text("${item.label} ${states.values.count { it == item }}") })
        }
    }
    Text(notice, padding, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    if (job != null) TextButton(onClick = { job?.cancel() }, modifier = padding) { Text("取消处理") }
    else if (filter == MatchState.Pending) {
        Button(onClick = { start(targets.filter { it.key in chosen }) }, modifier = padding,
            enabled = ready && chosen.isNotEmpty()) { Text("补全选中的 ${chosen.size} 首") }
    }
    val visible = targets.filter { states[it.key] == filter }
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
        if (visible.isEmpty() && ready) item { Text("当前筛选下没有歌曲", Modifier.padding(12.dp)) }
        items(visible, key = { it.key }) { t ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                if (filter == MatchState.Pending) Checkbox(t.key in chosen, { checked ->
                    if (checked) chosen[t.key] = true else chosen.remove(t.key)
                }, enabled = ready)
                Column(Modifier.weight(1f)) {
                    Text(t.song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(errors[t.key] ?: t.song.displayArtist.ifBlank { t.song.source },
                        color = if (t.key in errors) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (t.key in errors) TextButton(onClick = { start(listOf(t)) }, enabled = ready) { Text("重试") }
            }
        }
    }
}
