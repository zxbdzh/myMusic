package com.github.mytv.music.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.mytv.music.ui.ConfirmDialog
import com.github.mytv.music.ui.MusicActions
import com.github.mytv.music.ui.MusicUiState
import com.github.mytv.music.ui.SavedLyric
import com.github.mytv.music.ui.components.CollectionSearchField
import com.github.mytv.music.ui.components.IconButton
import com.github.mytv.music.ui.components.LocalAppSnackbar
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.components.PageScaffold
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.formatTime
import com.github.mytv.music.ui.player.share.PickLine
import com.github.mytv.music.ui.player.share.ShareOverlay
import com.github.mytv.music.ui.player.share.SharePage
import com.github.mytv.music.ui.player.share.ShareSession
import com.github.mytv.music.ui.theme.LocalSeedColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun SavedLyric.cardSession(entries: List<SavedLyric>, seed: Color): ShareSession {
    val recording = entries.filter { sameRecording(it) }.sortedWith(compareBy({ it.timeMs }, { it.index }))
    val lines = recording.mapIndexed { order, row ->
        PickLine(order, row.index, row.timeMs, row.text, row.translation)
    }
    return ShareSession(song, "", lines, timeMs >= 0, seed, recording.indexOf(this), fromFavorites = true)
}

@Composable
internal fun SavedLyricsScreen(state: MusicUiState, actions: MusicActions, onBack: () -> Unit) {
    val store = actions.model.savedLyrics
    val entries by store.entries.collectAsState(initial = null)
    val visible = entries.orEmpty()
    val window = LocalAppWindow.current
    val seed = LocalSeedColor.current
    val snackbar = LocalAppSnackbar.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var remove by remember(visible) { mutableStateOf<SavedLyric?>(null) }
    var share by remember(visible) { mutableStateOf<ShareSession?>(null) }
    val matches = remember(visible, query) { visible.filter { it.matches(query.trim()) } }
    val search: @Composable (Modifier) -> Unit = { modifier ->
        CollectionSearchField(query, { query = it }, modifier, placeholder = "搜索歌名或歌手")
    }
    PageScaffold(
        title = "收藏的歌词",
        subtitle = "本机 · ${matches.size} 句",
        large = false,
        onBack = onBack,
        actions = { if (window.isTv) search(Modifier.width(238.dp)) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = window.gutter)) {
            if (!window.isTv) search(Modifier)
            if (matches.isEmpty()) {
                val hint = when {
                    entries == null -> "正在读取收藏…"
                    visible.isNotEmpty() -> "没有匹配的歌词"
                    window.isTv -> "在播放页打开「分享歌词」，选句后点「收藏」"
                    else -> "在全屏歌词中长按一句，点「收藏」"
                }
                Text(hint, Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(matches, key = { it.key }) { line ->
                    val song = line.song
                    val provider = state.providers.find { it.id == song.source }?.name ?: song.source
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                Modifier.weight(1f).tvFocusRing(scale = 1.01f)
                                    .clickable(enabled = line.timeMs >= 0, onClickLabel = "从原句重听") {
                                        actions.model.replayLyric(line)
                                    }.padding(horizontal = 16.dp, vertical = if (window.isTv) 10.dp else 16.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val time = if (line.timeMs >= 0) formatTime(line.timeMs) else "无时间轴"
                                val source = if (line.download != null) "$provider · 下载版" else provider
                                Text("$time  ·  $source", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Text(line.text, style = MaterialTheme.typography.titleMedium)
                                if (line.translation.isNotBlank()) Text(line.translation, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    listOf(song.title, song.subtitle).filter(String::isNotBlank).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { share = line.cardSession(visible, seed) }) {
                                Icon(Icons.Filled.Share, "选择同一录音的歌词制作卡片")
                            }
                            IconButton(onClick = { remove = line }) {
                                Icon(Icons.Filled.Bookmark, "取消收藏", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
    remove?.let { line ->
        ConfirmDialog(
            title = "取消收藏这句歌词？", message = line.text, confirmLabel = "取消收藏", dismissLabel = "保留",
            onConfirm = {
                scope.launch {
                    try {
                        store.remove(line)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        snackbar.showSnackbar("取消收藏失败，请核对账号后重试")
                    }
                }
            },
            onDismiss = { remove = null },
        )
    }
    share?.let { session ->
        Dialog(
            onDismissRequest = { if (session.page == SharePage.Share) session.page = SharePage.Pick else share = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(Modifier.fillMaxSize()) {
                ShareOverlay(session, state, actions, remember { mutableIntStateOf(-1) }, "") { share = null }
            }
        }
    }
}
