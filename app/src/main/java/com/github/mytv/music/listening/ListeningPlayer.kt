package com.github.mytv.music.listening

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.mytv.music.ui.*
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.components.AppAlertDialog
import com.github.mytv.music.ui.player.PlaybackSpeedDialog
import com.github.mytv.music.playback.PlaybackSpeed
import com.github.mytv.music.ui.player.PlayerSpeedEntry
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.components.requestFocusWithRetry
import com.github.mytv.music.ui.player.LocalPlayerBottomChrome
import androidx.compose.ui.layout.onSizeChanged

@Composable
internal fun SwitchQueueButton(model: MusicViewModel, chapter: Boolean) {
    if (!model.fanqie.available) return
    val points by model.listeningHistory.points.collectAsState()
    if (points.isNotEmpty()) IconButton(onClick = model::switchQueue, modifier = Modifier.tvFocusRing()) {
        Icon(Icons.Filled.SwapHoriz, if (chapter) "切回音乐" else "切回听书")
    }
}
@Composable
internal fun ChapterDialog(state: MusicUiState, actions: MusicActions, dismiss: () -> Unit) {
    val index = state.queue.indexOfFirst { it.key == state.current?.key }.coerceAtLeast(0)
    val list = rememberLazyListState(index)
    val entry = remember { FocusRequester() }
    AppAlertDialog(onDismissRequest = dismiss, title = { Text("目录 · ${state.queue.size} 章") },
        confirmButton = { TextButton(dismiss, Modifier.tvFocusRing()) { Text("关闭") } },
        text = {
            com.github.mytv.music.ui.charts.TvDefaultFocus(entry)
            LazyColumn(Modifier.heightIn(max = 440.dp), state = list) {
                itemsIndexed(state.queue) { i, song ->
                    Text(if (i == index) "正在收听 · ${song.name}" else song.name,
                        Modifier.fillMaxWidth().then(if (i == index) Modifier.focusRequester(entry) else Modifier)
                            .tvFocusRing().clickable {
                                actions.playQueueIndex(i)
                                dismiss()
                            }.padding(vertical = 14.dp),
                        color = if (i == index) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                }
            }
        })
}

@Composable
internal fun ListeningPlayer(
    state: MusicUiState, position: State<Long>, actions: MusicActions, close: () -> Unit,
    queue: () -> Unit, timer: () -> Unit, sheetOpen: Boolean,
) {
    val model = actions.model
    val song = state.current ?: return
    var panel by remember(song.key) { mutableStateOf("") }
    val tv = LocalAppWindow.current.isTv
    val bottomChrome = LocalPlayerBottomChrome.current
    DisposableEffect(bottomChrome) { onDispose { bottomChrome.clear(FANQIE) } }
    val wide = LocalAppWindow.current.widthDp > 650
    val focus = remember { FocusRequester() }
    val lyrics = remember(song.key, state.lyricsKey, state.lyrics) {
        if (state.lyricsKey == song.key) LyricsParser.parse(state.lyrics).lines else emptyList()
    }
    BackHandler(!sheetOpen && panel.isEmpty(), close)
    LaunchedEffect(tv, sheetOpen, panel) { if (tv && !sheetOpen && panel.isEmpty()) focus.requestFocusWithRetry() }
    when (panel) {
        "reviews" -> ReviewDialog(model, song.albumId) { panel = "" }
        "speed" -> PlaybackSpeedDialog(PlayerSpeedEntry(state.playbackSpeed) { actions.setPlaybackSpeed(it) },
            description = "听书和音乐分别记忆倍速。开启听书同步后，同一账号沿用上次手动选择的倍速。") { panel = "" }
        "tone" -> AppAlertDialog(onDismissRequest = { panel = "" }, title = { Text("本书音色") },
            confirmButton = { TextButton({ panel = "" }, Modifier.tvFocusRing()) { Text("关闭") } },
            text = {
                RequestPanel(song.albumId, load = { model.fanqie.call("detail", "id" to song.albumId) }) { detail ->
                    val tones = detail.optJSONArray("tones")
                    val choices = mapOf("0" to "默认", "1" to "甜美少女", "2" to "清亮青叔", "5" to "开朗青年", "6" to "温柔淑女")
                    val ids = (listOf("0") + List(tones?.length() ?: 0) { tones!!.getString(it) }).distinct()
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(ids) { id ->
                            TextButton(modifier = Modifier.fillMaxWidth().tvFocusRing(), onClick = {
                                if (song.extra["tone"] != id) model.playBook(song.albumId, song.id, tone = id)
                                panel = ""
                            }) {
                                Text((choices[id] ?: "音色 $id") + if (song.extra["tone"] == id) " · 当前" else "")
                            }
                        }
                    }
                }
            })
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = if (wide) 36.dp else 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(close, Modifier.tvFocusRing()) { Icon(Icons.Filled.KeyboardArrowDown, "收起播放页") }
                Text(song.artist, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(model::switchQueue, Modifier.tvFocusRing()) { Text("切回音乐") }
            }
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (wide) Cover(song.cover, song.artist, 172.dp)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!wide) Cover(song.cover, song.artist, 64.dp)
                        Text(song.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                    if (lyrics.isEmpty()) {
                        Text(if (state.lyricsKey == song.key) "本章暂无字幕" else "正在载入字幕…",
                            Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val list = rememberLazyListState()
                        val active by remember(lyrics) { derivedStateOf { LyricsParser.activeLineIndex(lyrics, position.value) } }
                        LaunchedEffect(active) { if (active >= 0) list.scrollToItem((active - 1).coerceAtLeast(0)) }
                        LazyColumn(Modifier.weight(1f).padding(top = 12.dp), state = list) {
                            itemsIndexed(lyrics) { i, line ->
                                Text(line.text, Modifier.fillMaxWidth().tvFocusRing().clickable { actions.seek(line.timeMs) }.padding(vertical = 10.dp),
                                    color = if (i == active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = if (i == active) FontWeight.Bold else FontWeight.Normal,
                                    style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
            if (state.playbackNotice.isNotBlank()) Text(state.playbackNotice, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Column(Modifier.onSizeChanged { bottomChrome.report(FANQIE, it.height) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val duration = state.duration.coerceAtLeast(1)
                    var drag by remember(song.key) { mutableStateOf<Float?>(null) }
                    Text(clock(position.value))
                    Slider(value = drag ?: (position.value.toFloat() / duration).coerceIn(0f, 1f), onValueChange = { drag = it },
                        modifier = Modifier.weight(1f), onValueChangeFinished = { drag?.let { actions.seek((duration * it).toLong()) }; drag = null })
                    Text(clock(duration))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ actions.transport("previous") }, Modifier.tvFocusRing()) { Icon(Icons.Filled.SkipPrevious, "上一章") }
                    TextButton({ actions.seek((position.value - 15000).coerceAtLeast(0)) }, Modifier.tvFocusRing()) { Text("−15 秒") }
                    FilledIconButton({ actions.transport("play") }, Modifier.size(56.dp).focusRequester(focus).tvFocusRing()) {
                        Icon(if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.playing) "暂停" else "播放")
                    }
                    TextButton({ actions.seek((position.value + 15000).coerceAtMost(state.duration)) }, Modifier.tvFocusRing()) { Text("+15 秒") }
                    IconButton({ actions.transport("next") }, Modifier.tvFocusRing()) { Icon(Icons.Filled.SkipNext, "下一章") }
                }
                LazyRow(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                    item { TextButton(queue, Modifier.tvFocusRing()) { Text("目录") } }
                    item { TextButton({ panel = "speed" }, Modifier.tvFocusRing()) { Text(PlaybackSpeed.label(state.playbackSpeed)) } }
                    if (song.extra["recorded"] != "true") item { TextButton({ panel = "tone" }, Modifier.tvFocusRing()) { Text("音色") } }
                    item { TextButton(timer, Modifier.tvFocusRing()) { Text("定时") } }
                    item { TextButton({ panel = "reviews" }, Modifier.tvFocusRing()) { Text("书评") } }
                    item { ShelfButton(model, song.extra["plain"].orEmpty()) }
                }
            }
        }
    }
}
