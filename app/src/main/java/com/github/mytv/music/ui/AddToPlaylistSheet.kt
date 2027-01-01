package com.github.mytv.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import com.github.mytv.music.data.catalogProviderId
import com.github.mytv.music.data.native.playlistKey
import com.github.mytv.music.ui.components.AppAlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.mytv.music.data.ProviderInfo
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.ai.AiSettings
import com.github.mytv.music.harness.HarnessConfig
import com.github.mytv.music.ui.components.Button
import com.github.mytv.music.ui.components.FilledTonalButton
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.components.TextButton
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.harness.rememberHarnessRuntime
import com.github.mytv.music.ui.library.libraryPlaylistGroups
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch

// 电视没有滑动手势，长按、菜单和本地单曲仍共用根窗口的同一个面板。
internal val LocalPlaylistPicker = androidx.compose.runtime.staticCompositionLocalOf<((Song) -> Unit)?> { null }

/**
 * 播放页「加到歌单」面板（设计稿 04 节）：沿用 [PlaylistPickerSheet] 的勾选模式。
 * 每行右边是勾选框，已经有这首（含同一首的其他平台版本）的勾上；点一下加入或移出，带撤销，面板不自动关，
 * 可以一次加到几个歌单。顶上「新建歌单」建好直接把这首放进去。
 * 本地按索引即时分组，平台绑定逐项只读核对。待查行没有增删入口。
 * 绑定了平台歌单的行标出改了以后会怎样，规则同歌单详情页：平台能写的写回平台，平台没有写接口的改了就解除绑定，
 * 收藏来的（不是自己的）歌单不能改。
 * 提示条放在面板里：面板是单独的窗口，外壳的 Snackbar 被它盖着，看不见也点不到撤销。
 */
@Composable
fun AddToPlaylistSheet(
    song: Song,
    providers: List<ProviderInfo>,
    actions: MusicActions,
    onDismiss: () -> Unit,
    /** 默认选中的分组 id（空串是本地）；由调用方按「这首歌的音源」算好，见 [defaultPlaylistGroup]。 */
    defaultGroup: String? = null,
) {
    val cookies by actions.model.playlistAccounts.collectAsState(initial = null)
    val account = cookies ?: return
    key(song.playlistKey) {
        val opened = remember { account }
        if (opened != account) {
            LaunchedEffect(Unit) { onDismiss() }
        } else {
            PlaylistContents(song, providers, actions, onDismiss, defaultGroup, opened)
        }
    }
}

@Composable
private fun PlaylistContents(
    song: Song, providers: List<ProviderInfo>, actions: MusicActions, onDismiss: () -> Unit,
    defaultGroup: String?, cookies: Map<String, String>,
) {
    val playlists by actions.localPlaylists.collectAsState()
    val containing by remember { actions.playlistsContaining(song) }.collectAsState(initial = null)
    val aliases by remember { actions.model.playlistSongKeys(song) }.collectAsState(initial = null)
    val keys = aliases ?: return
    val local = containing ?: return
    val bound = remember(playlists) { playlists.filter { it.bound } }
    fun cookie(row: LocalPlaylistSummary) = cookies[row.linkProvider.catalogProviderId()].orEmpty()
    val context = LocalContext.current.applicationContext
    var loaded by remember(bound, keys) { mutableStateOf<PlaylistScan?>(null) }
    LaunchedEffect(bound, keys) {
        loaded = withContext(Dispatchers.IO) {
            val accounts = bound.associate { it.linkProvider to cookie(it) }
            loadPlaylistScan(context.getSharedPreferences("playlist_scan", 0), scanKey(keys, accounts), bound)
        }
    }
    val scan = loaded ?: remember(bound) { PlaylistScan(bound, ScanProgress(paused = true)) }
    val next = scan.next
    LaunchedEffect(scan, next) {
        if (next != null) scan.check(next) {
            withContext(Dispatchers.IO) { actions.model.checkMembership(next, keys, cookie(next)) }
        }
    }
    val inPlaylists = playlists.filter { if (it.bound) scan.result(it.id)?.present == true else it.id in local }
        .mapTo(hashSetOf()) { it.id }
    val open = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { open.set(false) } }
    val tv = LocalAppWindow.current.isTv
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val harness = rememberHarnessRuntime()
    val harnessState by harness.state.collectAsState()
    val ai by harness.classification.collectAsState()
    var busy by remember { mutableStateOf(emptySet<String>()) }
    val order = remember { mutableListOf<String>() }
    val ordered = remember(playlists) {
        val known = order.toHashSet()
        order.addAll(0, playlists.map { it.id }.filter { it !in known })
        val byId = playlists.associateBy { it.id }
        order.retainAll(byId.keys)
        order.mapNotNull { byId[it] }
    }
    val byId = remember(ordered) { ordered.associateBy { it.id } }

    // 分组跟着歌单列表更新（新建 / 删掉歌单后 tab 要跟上）；默认选中项按当前音源算
    val groups = remember(ordered) { libraryPlaylistGroups(ordered).keys.toList() }
    // 默认分组不写成 state：冷启动时 localPlaylists 还是空列表，groups 要等几帧才有内容，
    // 写死就永远是「全部」了。用户手选过之后才换成 chosenGroup（分组被删 / 解绑一样回到「全部」）
    var chosenGroup by remember(song.key) { mutableStateOf<String?>(null) }
    var groupPicked by remember(song.key) { mutableStateOf(false) }
    val group = when {
        groupPicked -> chosenGroup?.takeIf { it in groups }
        else -> resolvePlaylistGroup(defaultGroup, groups)
    }
    // 只有一类歌单时不显示 tab，保持原来的扁平列表；PlaylistGrouping 每次重组都新建会让面板没法跳过重组
    val grouping: PlaylistGrouping? = remember(groups, group, providers) {
        if (groups.size > 1) {
            PlaylistGrouping(
                groups = groups,
                selected = group,
                providers = providers,
                onSelect = { picked -> chosenGroup = picked; groupPicked = true },
            )
        } else {
            null
        }
    }

    fun binding(playlist: LocalPlaylistSummary): PlaylistBinding {
        if (!playlist.bound) return PlaylistBinding.None
        val info = providers.find { it.id == playlist.linkProvider } ?: return PlaylistBinding.ReadOnly
        val platform = providerName(providers, playlist.linkProvider)
        return when {
            !info.playlistWrite -> PlaylistBinding.Unbinds
            scan.result(playlist.id)?.writable == false -> PlaylistBinding.ReadOnly
            else -> PlaylistBinding.WriteBack(platform)
        }
    }

    // 电视的焦点落点：当前分组里第一个还没加入、能改的歌单
    val focusTarget = ordered.firstOrNull {
        it.id !in inPlaylists &&
            binding(it) != PlaylistBinding.ReadOnly &&
            (group == null || playlistGroupOf(it) == group)
    }?.id

    fun show(text: String, undo: (() -> Unit)? = null) {
        if (text.isBlank()) return
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                message = text,
                actionLabel = if (undo != null) "撤销" else null,
                // 电视上要走到“撤销”得按几下方向键，多留一会儿
                duration = if (tv) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }

    // 已发出的操作由 ViewModel 收尾，结果不明只能触发只读核对。
    fun run(id: String, job: () -> Deferred<PlaylistEditResult>, done: (PlaylistEditResult) -> Unit) {
        if (id in busy) return
        busy = busy + id
        scope.launch {
            val result = try {
                job().await()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                PlaylistEditResult(changed = false, text = "无法核对歌单，请检查网络后重试", error = true)
            } finally {
                busy = busy - id
            }
            if (byId[id]?.bound == true && !result.changed) scan.invalidate(id)
            if (result.changed) done(result) else show(result.text)
        }
    }

    fun edit(row: LocalPlaylistSummary, removing: Boolean) {
        val suffix = binding(row).suffix
        run(row.id, { actions.model.editMembership(row, song, cookie(row), removing, stillOpen = open::get) }) { result ->
            val verb = if (removing) "已移出" else "已加入"
            show("$verb「${row.name}」$suffix") {
                val current = actions.localPlaylists.value.firstOrNull { it.id == row.id }
                if (current == null || !current.matches(result.edited)) {
                    show("歌单已变化，无法撤销")
                } else {
                    run(row.id, { actions.model.editMembership(current, song, cookie(current), !removing, undo = result, stillOpen = open::get) }) { }
                }
            }
        }
    }

    // 核对结果返回时列表会移动。平台操作再显示一次明确的目标和方向。
    var confirm by remember { mutableStateOf<Pair<LocalPlaylistSummary, Boolean>?>(null) }
    confirm?.let { (row, removing) ->
        val verb = if (removing) "移出" else "加入"
        AppAlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("$verb「${row.name}」？") },
            text = { Text("${song.title} · ${binding(row).note}") },
            confirmButton = {
                TextButton(onClick = { confirm = null; edit(row, removing) }, modifier = Modifier.tvFocusRing(CircleShape)) { Text(verb) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }, modifier = Modifier.tvFocusRing(CircleShape)) { Text("取消") }
            },
        )
    }

    var aiBusy by remember(song.key) { mutableStateOf(false) }
    var aiResult by remember(song.key) { mutableStateOf<PlaylistRecommendation?>(null) }
    var shown by remember(song.key) { mutableStateOf(emptySet<String>()) }
    var aiError by remember(song.key) { mutableStateOf("") }

    fun runAi() {
        if (aiBusy) return
        aiBusy = true
        aiError = ""
        aiResult = null
        scope.launch {
            try {
                val result = harness.suggestPlaylist(song, shown)
                aiResult = result
                if (result == null) {
                    aiError = "没有合适的歌单，可以手动选择"
                    shown = emptySet()
                } else shown = shown + result.playlist.id
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                aiError = error.message?.takeIf { it.isNotBlank() } ?: "AI 推荐失败"
            } finally {
                aiBusy = false
            }
        }
    }

    val aiHeader: @Composable () -> Unit = {
        val result = aiResult
        val suggested = result?.playlist
        val reason = result?.reason.orEmpty()
        Column(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when {
                aiBusy -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("AI 正在看你的歌单…", style = MaterialTheme.typography.bodyMedium)
                }
                result != null && suggested != null -> Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("AI 推荐 · ${result.source} · ${suggested.name}", style = MaterialTheme.typography.titleMedium)
                        }
                        if (reason.isNotBlank()) {
                            Text(
                                reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (suggested.id in inPlaylists) {
                                Text("已在歌单里", style = MaterialTheme.typography.bodySmall)
                            } else {
                                Button(
                                    enabled = suggested.id in byId && suggested.id !in busy &&
                                        (!suggested.bound || scan.result(suggested.id)?.writable == true),
                                    onClick = {
                                        val row = byId.getValue(suggested.id)
                                        run(suggested.id, {
                                            actions.model.editMembership(row, song, cookie(row), false, recommendation = result, stillOpen = open::get)
                                        }) {
                                            show("已加到「${suggested.name}」")
                                            aiResult = null
                                            shown = emptySet()
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(CircleShape),
                                ) { Text("加入") }
                            }
                            TextButton(
                                enabled = suggested.id !in busy,
                                onClick = ::runAi,
                                modifier = Modifier.tvFocusRing(CircleShape),
                            ) { Text("换一个") }
                            TextButton(
                                enabled = suggested.id !in busy,
                                onClick = { aiResult = null; aiError = ""; shown = emptySet() },
                                modifier = Modifier.tvFocusRing(CircleShape),
                            ) { Text("忽略") }
                        }
                    }
                }
                else -> FilledTonalButton(
                    onClick = ::runAi,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).tvFocusRing(CircleShape),
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("AI 推荐", style = MaterialTheme.typography.titleSmall)
                }
            }
            if (aiError.isNotBlank()) {
                Text(
                    aiError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    val added = inPlaylists.size
    PlaylistPickerSheet(
        playlists = ordered,
        onPick = { id ->
            val row = byId.getValue(id)
            if (row.bound) {
                scan.result(id)?.takeIf { it.writable == true }?.let { confirm = row to it.present }
            } else edit(row, id in inPlaylists)
        },
        onCreate = { name ->
            scope.launch {
                val result = actions.createPlaylistWithSong(name, song).await()
                show(if (result.changed) "已新建「$name」并加入这首" else result.text)
            }
        },
        onDismiss = onDismiss,
        title = "加到歌单",
        subtitle = "${song.title} · ${song.artist} · 已在 $added 个歌单里",
        checks = { id ->
            val playlist = byId.getValue(id)
            val binding = binding(playlist)
            val pending = playlist.bound && scan.result(id) == null
            val verify = playlist.bound && scan.result(id)?.writable == null
            val hint = when {
                verify && !pending -> "权限待核对 · 点按重试"
                scan.failed(id) -> "检查失败 · 点按重试"
                next?.id == id -> "正在核对这首歌"
                pending -> "点按优先核对"
                else -> binding.note
            }
            PlaylistCheck(
                checked = id in inPlaylists,
                busy = id in busy || next?.id == id,
                note = if (group == null && grouping != null && (pending || binding !is PlaylistBinding.WriteBack)) {
                    val source = if (playlist.bound) providerName(providers, playlist.linkProvider) else "本地"
                    listOf(source, hint).filter { it.isNotBlank() }.joinToString(" · ")
                } else hint,
                locked = !pending && binding == PlaylistBinding.ReadOnly,
                verify = if (verify) ({ loaded?.prioritize(id) }) else null,
                pending = pending,
            )
        },
        snackbar = snackbar,
        // 只有开启 AI 且选好可用模型时才显示入口；分组 tab 与电视焦点按官方最新实现走
        header = {
            if (aiRecommendationAvailable(ai, harnessState.configs)) aiHeader()
            if (bound.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (loaded == null) "读取进度…" else "平台歌单 · " + scan.label,
                        Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium,
                        color = if (scan.failures > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (loaded != null && (next != null || scan.paused && scan.done < bound.size)) {
                        TextButton(
                            onClick = { if (next != null) scan.pause() else scan.resume() },
                            modifier = Modifier.tvFocusRing(CircleShape),
                        ) { Text(if (next != null) "暂停" else "继续") }
                    }
                    if (scan.failures > 0) {
                        TextButton(onClick = scan::retry, modifier = Modifier.tvFocusRing(CircleShape)) { Text("重试") }
                    }
                }
            }
        },
        // 电视焦点落在当前分组里第一个还没加入、能改的歌单上（tab 上按确认才进列表）
        focusId = focusTarget,
        grouping = grouping,
    )
}

/** 开启 AI 且分类模型仍可用（或旧式地址与模型完整）时才显示加歌面板的 AI 推荐入口。 */
internal fun aiRecommendationAvailable(ai: AiSettings, configs: List<HarnessConfig>): Boolean {
    if (!ai.enabled) return false
    if (ai.configId.isNotBlank()) return configs.any { it.id == ai.configId }
    return ai.baseUrl.isNotBlank() && ai.model.isNotBlank()
}

/** 绑定歌单在面板里的说明（[note]）和改完后提示的后半句（[suffix]）。 */
private sealed class PlaylistBinding(val note: String, val suffix: String) {
    data object None : PlaylistBinding("", "")

    /** 平台能写：加入 / 移出同时改平台上的歌单。 */
    class WriteBack(platform: String) : PlaylistBinding("写回$platform", "，并写回$platform")

    /** 平台没有写接口：改了就和平台歌单解绑，之后手动维护（同歌单详情页的“编辑即解绑”）。 */
    data object Unbinds : PlaylistBinding("改动后解除绑定", "，歌单已解除绑定")

    /** 收藏来的歌单（不是当前账号自己的）：不能改。 */
    data object ReadOnly : PlaylistBinding("当前账号只读", "")
}
