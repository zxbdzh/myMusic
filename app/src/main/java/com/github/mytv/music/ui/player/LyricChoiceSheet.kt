package com.github.mytv.music.ui.player

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.github.mytv.music.data.Playlist
import com.github.mytv.music.data.Song
import com.github.mytv.music.ui.LyricChoice
import com.github.mytv.music.ui.LyricField
import com.github.mytv.music.ui.LyricPreview
import com.github.mytv.music.ui.LyricResults
import com.github.mytv.music.ui.MusicViewModel
import com.github.mytv.music.ui.components.AdaptiveSheet
import com.github.mytv.music.ui.components.AppDropdownMenu
import com.github.mytv.music.ui.components.Button
import com.github.mytv.music.ui.components.DropdownMenuItem
import com.github.mytv.music.ui.components.FilterChip
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.components.SheetDismissGuard
import com.github.mytv.music.ui.components.TextButton
import com.github.mytv.music.ui.components.requestFocusWithRetry
import com.github.mytv.music.ui.components.tvFieldFocusExit
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.formatDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun LyricChoiceSheet(song: Song, version: String?, model: MusicViewModel, onDismiss: () -> Unit) {
    val sources = model.lyricSources()
    var field by remember { mutableStateOf(LyricField.Title) }
    var query by remember { mutableStateOf(song.name) }
    var sourceId by remember { mutableStateOf(song.source) }
    val available = sources.filter {
        when (field) {
            LyricField.Title -> true
            LyricField.Artist -> it.searchArtist
            LyricField.Album -> it.searchAlbum && it.albumSongs
        }
    }
    val source = available.find { it.id == sourceId } ?: available.firstOrNull()
    var menu by remember { mutableStateOf(false) }
    val trigger = remember { FocusRequester() }
    var results by remember(field, source?.id, query) { mutableStateOf<LyricResults?>(null) }
    var group by remember(field, source?.id, query) { mutableStateOf<Playlist?>(null) }
    var tracks by remember { mutableStateOf(emptyList<Song>()) }
    var preview by remember { mutableStateOf<LyricPreview?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var missingDefault by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf<LyricChoice?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun request(failure: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                block()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = failure
            } finally {
                busy = false
            }
        }
    }

    fun search(selected: Playlist? = null) {
        if (source == null || query.isBlank()) return
        request("查找失败，请重试或切换音源") {
            val found = model.findLyrics(source.id, field, query, selected)
            if (selected == null) results = found else tracks = found.songs
            group = selected
        }
    }

    fun ask(target: LyricChoice?) {
        error = ""
        missingDefault = false
        choice = target
        confirm = true
    }

    fun applyChoice(clearWithoutLyrics: Boolean = false) {
        request("更换失败，原选择已保留。请重试。") {
            if (model.changeLyrics(song, choice, clearWithoutLyrics)) onDismiss() else missingDefault = true
        }
    }

    AdaptiveSheet(
        title = if (preview != null) "预览歌词" else "更换歌词",
        subtitle = listOf(song.title, song.subtitle).filter(String::isNotBlank).joinToString(" · "),
        onDismiss = onDismiss,
        dismissGuard = SheetDismissGuard({ confirm && busy }, {}),
    ) {
        val focus = LocalFocusManager.current
        val row = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        val sample = preview
        val tv = LocalAppWindow.current.isTv
        if (confirm) {
            if (sample != null) {
                PreviewLines(sample, row.weight(1f))
            } else {
                Column(row.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
                    if (missingDefault) {
                        Text("未读到默认歌词", style = MaterialTheme.typography.titleLarge)
                        Text("原选择已保留。可能暂时无法连接，或这首歌没有歌词。仍要清除选择并恢复默认吗？")
                    } else {
                        Text(if (choice == null) "恢复默认歌词？" else "标为纯音乐？", style = MaterialTheme.typography.titleLarge)
                        Text(if (choice == null) "清除这首歌的手动选择，重新读取默认歌词。"
                            else "只对这首歌隐藏歌词，随时可以恢复默认。")
                    }
                    Text("本地歌词文件会保留。")
                }
            }
        } else {
            key(group, results) {
                LazyColumn(row.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!tv || results == null) item {
                        Text(
                            "当前 · " + (version?.ifEmpty { "默认歌词" } ?: "正在读取"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    val selected = group
                    // 电视短屏上输入区会占掉整个视口，结果单独展示，返回保留关键词。
                    if (selected == null && (!tv || results == null)) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LyricField.entries.forEach { option ->
                                    FilterChip(
                                        selected = field == option,
                                        enabled = !busy,
                                        onClick = {
                                            if (field != option) {
                                                field = option
                                                error = ""
                                                query = when (option) {
                                                    LyricField.Title -> song.name
                                                    LyricField.Artist -> song.displayArtist
                                                    LyricField.Album -> song.album
                                                }
                                            }
                                        },
                                        label = { Text(option.label) },
                                        modifier = Modifier.tvFocusRing(),
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    query, { query = it; error = "" },
                                    modifier = Modifier.weight(1f).tvFieldFocusExit(),
                                    label = { Text(field.label) }, singleLine = true, enabled = !busy,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); search() }),
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = { focus.clearFocus(); search() },
                                    enabled = !busy && query.isNotBlank() && source != null,
                                    modifier = Modifier.lyricFocus(remember { query.isNotBlank() && source != null }).tvFocusRing(),
                                ) { Text("查找") }
                            }
                            if (source == null) {
                                Text("请在设置中启用支持按${field.label}查歌词的音源。")
                            } else {
                                Box {
                                    TextButton(
                                        onClick = { menu = true }, enabled = !busy,
                                        modifier = Modifier.focusRequester(trigger).tvFocusRing(),
                                    ) { Text("音源 · ${source.name} ▾") }
                                    AppDropdownMenu(menu, { menu = false }, restoreFocus = trigger) {
                                        available.forEach { provider ->
                                            DropdownMenuItem(
                                                text = { Text(provider.name) },
                                                onClick = { sourceId = provider.id; menu = false; error = "" },
                                                modifier = Modifier.tvFocusRing(),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item {
                            TextButton({
                                if (selected == null) results = null else group = null
                                error = ""
                            }, Modifier.tvFocusRing(), enabled = !busy) {
                                Text(if (selected == null) "‹ 返回查找" else "‹ 返回${field.label}列表")
                            }
                            if (selected != null) Text(selected.name, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    if (selected == null) itemsIndexed(results?.groups.orEmpty()) { index, entry ->
                        ChoiceRow(entry.name, entry.creator, !busy, index == 0) { search(entry) }
                    }
                    val songs = if (selected != null) tracks else results?.songs.orEmpty()
                    itemsIndexed(songs) { index, candidate ->
                        val duration = if (candidate.duration > 0) formatDuration(candidate.duration) else ""
                        val detail = listOf(candidate.subtitle, duration).filter(String::isNotBlank).joinToString(" · ")
                        ChoiceRow(candidate.title, detail, !busy, index == 0) {
                            request("未能取得可用歌词，原选择已保留。请重试或选择其他版本。") {
                                val loaded = model.previewLyrics(requireNotNull(source).id, candidate)
                                preview = loaded
                                ask(loaded.choice)
                            }
                        }
                    }
                    if (results != null && songs.isEmpty() && (selected != null || results?.groups.isNullOrEmpty())) {
                        item { Text("没有找到结果，请换个关键词或音源。") }
                    } else if (!tv && results == null && source != null && !busy) {
                        item { Text("选择结果先预览，确认后只替换这首歌的显示，不改本地文件。", style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(row)
        if (error.isNotBlank()) Text(error, row, color = MaterialTheme.colorScheme.error)
        FlowRow(row, horizontalArrangement = Arrangement.SpaceBetween) {
            if (confirm) {
                TextButton({ preview = null; confirm = false; error = "" }, Modifier.lyricFocus(true).tvFocusRing(), enabled = !busy) { Text("返回") }
                if (missingDefault) {
                    TextButton({ applyChoice(true) }, Modifier.tvFocusRing(), enabled = !busy) { Text("仍清除选择") }
                }
                Button({ applyChoice() }, Modifier.tvFocusRing(), enabled = !busy) {
                    Text(when {
                        missingDefault -> "重试"
                        sample != null -> "确认使用"
                        choice == null -> "确认恢复"
                        else -> "确认标记"
                    })
                }
            } else {
                TextButton(onDismiss, Modifier.tvFocusRing()) { Text("取消") }
                TextButton({ ask(null) }, Modifier.tvFocusRing(), enabled = !busy && !version.isNullOrEmpty()) { Text("恢复默认") }
                TextButton({ ask(LyricChoice.Instrumental) }, Modifier.tvFocusRing(), enabled = !busy) { Text("标为纯音乐") }
            }
        }
    }
}

@Composable
private fun Modifier.lyricFocus(initial: Boolean): Modifier {
    if (!initial || !LocalAppWindow.current.isTv) return this
    val target = remember { FocusRequester() }
    LaunchedEffect(target) { target.requestFocusWithRetry() }
    return focusRequester(target)
}

@Composable
private fun ChoiceRow(title: String, detail: String, enabled: Boolean, first: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().lyricFocus(first).tvFocusRing(scale = 1.02f).clickable(enabled = enabled, onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PreviewLines(sample: LyricPreview, modifier: Modifier) {
    val lines = remember(sample) { sample.parsed.displayLines() }
    val first = remember(lines) { lines.indexOfFirst { it.words.isNotEmpty() } }
    var active by remember { mutableIntStateOf(first) }
    val capabilities = remember(lines) {
        listOf(
            if (first >= 0) "逐字 · 点句预览" else if (sample.parsed.synced) "逐行" else "纯文本",
            if (lines.any { it.translation.isNotBlank() }) "翻译" else "无翻译",
            if (lines.any { it.romanization.isNotBlank() }) "音译" else "无音译",
        ).joinToString("  /  ")
    }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(sample.choice.label, style = MaterialTheme.typography.titleMedium)
            Text(capabilities, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        items(lines.size) { index ->
            val line = lines[index]
            Column(Modifier.fillMaxWidth().tvFocusRing(scale = 1.02f).clickable { active = index }.padding(6.dp)) {
                if (index == active && line.words.isNotEmpty()) {
                    // 只循环本句的原始时间轴，不移动播放器进度。
                    val position = remember { mutableLongStateOf(line.words.first().startMs) }
                    LaunchedEffect(line) {
                        val start = line.words.first().startMs
                        val period = (line.words.last().endMs - start + 700L).coerceAtLeast(1000L)
                        val epoch = SystemClock.uptimeMillis()
                        while (true) {
                            position.longValue = start + (SystemClock.uptimeMillis() - epoch) % period
                            delay(100)
                        }
                    }
                    KaraokeLine(line, position, true, MaterialTheme.typography.titleLarge)
                } else {
                    Text(line.text, style = MaterialTheme.typography.titleLarge)
                }
                if (line.romanization.isNotBlank()) Text(line.romanization, color = MaterialTheme.colorScheme.primary)
                if (line.translation.isNotBlank()) Text(line.translation, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
