package com.github.mytv.music.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SwapHoriz
import com.github.mytv.music.ui.components.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.github.mytv.music.ui.components.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.github.mytv.music.data.BackupGroup
import com.github.mytv.music.data.BackupPreview
import com.github.mytv.music.data.BackupRow
import com.github.mytv.music.data.BackupStatus
import com.github.mytv.music.data.CoverShapeChoice
import com.github.mytv.music.data.CrossfadeAnimation
import com.github.mytv.music.data.CrossfadeMode
import com.github.mytv.music.data.HapticStrength
import com.github.mytv.music.data.LibraryPlaylistSort
import com.github.mytv.music.data.LyricAutoSwitch
import com.github.mytv.music.data.LyricSubline
import com.github.mytv.music.data.LyricsBackgroundMode
import com.github.mytv.music.data.MiniPlayerTarget
import com.github.mytv.music.data.NotificationLyricsMode
import com.github.mytv.music.data.PosterTint
import com.github.mytv.music.data.RhythmIntensity
import com.github.mytv.music.data.StageBackdropStyle
import com.github.mytv.music.data.StageSpectrumStyle
import com.github.mytv.music.data.SwipeAction
import com.github.mytv.music.data.SwipePrefsCodec
import com.github.mytv.music.data.TabletopTop
import com.github.mytv.music.data.TvDockAction
import com.github.mytv.music.data.TvNowPlaying
import com.github.mytv.music.data.TvProgressStyle
import com.github.mytv.music.data.TvQrCorner
import com.github.mytv.music.data.TvTransportAlign
import com.github.mytv.music.data.backupFields
import com.github.mytv.music.data.native.AudioQuality
import com.github.mytv.music.ui.StartupPage
import com.github.mytv.music.ui.adaptive.DialogAvoidsFold
import com.github.mytv.music.ui.components.AppAlertDialog
import com.github.mytv.music.ui.components.AppDialog
import com.github.mytv.music.ui.components.DeviceKind
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.library.label
import com.github.mytv.music.ui.player.label
import com.github.mytv.music.ui.player.stage.LyricVisualizers
import com.github.mytv.music.ui.player.stage.backdropLabel
import com.github.mytv.music.ui.player.stage.label
import com.github.mytv.music.ui.player.stage.spectrumLabel
import com.github.mytv.music.ui.poster.label
import com.github.mytv.music.ui.theme.BlurMode
import com.github.mytv.music.ui.theme.ColorSource
import com.github.mytv.music.ui.theme.FontScale
import com.github.mytv.music.ui.theme.LayoutMode
import com.github.mytv.music.ui.theme.SchemeStyle
import com.github.mytv.music.ui.theme.label

private val DeviceKind.label get() = when (this) {
    DeviceKind.Phone -> "手机"
    DeviceKind.Tablet -> "平板"
    DeviceKind.Tv -> "电视"
}

@Composable
private fun BackupOption(title: String, detail: String, state: ToggleableState?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).tvFocusRing(scale = 1.02f)
            .then(if (state != null) Modifier
                .triStateToggleable(state, role = Role.Checkbox, onClick = onClick) else Modifier.focusable(LocalAppWindow.current.isTv))
            .padding(horizontal = if (LocalAppWindow.current.isTv) 10.dp else 0.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state != null) TriStateCheckbox(state, onClick = null, modifier = Modifier.padding(horizontal = 8.dp))
    }
}

@Composable
internal fun BackupExportDialog(device: DeviceKind, onDismiss: () -> Unit, onExport: (Set<BackupGroup>) -> Unit) {
    var selected by remember { mutableStateOf(BackupGroup.entries.toSet()) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogAvoidsFold(); Text("选择备份内容") },
        text = {
            LazyColumn {
                items(BackupGroup.entries) { group ->
                    val detail = when (group) {
                        BackupGroup.Preferences -> "主题、播放、歌词显示等"
                        BackupGroup.Layout -> "仅保存适合当前" + device.label + "的布局"
                        BackupGroup.Songs -> "在线歌曲的歌词延迟和固定动画"
                    }
                    BackupOption(group.label, detail, ToggleableState(group in selected)) {
                        selected = if (group in selected) selected - group else selected + group
                    }
                }
                item { Text("不含账号、登录信息和设备路径。", Modifier.padding(top = 12.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onExport(selected) }, enabled = selected.isNotEmpty(), modifier = Modifier.tvFocusRing(CircleShape)) { Text("导出") }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.tvFocusRing(CircleShape)) { Text("取消") } },
    )
}

private fun BackupRow.display(value: Any?): String = when {
    value == null -> "未设置"
    value is Boolean -> if (value) "开" else "关"
    id.startsWith("offset:") -> "$value 毫秒"
    id.startsWith("pin:") || id == "lyric_visualizer" ->
        if ('#' in value.toString()) "本机自定义预设"
        else LyricVisualizers.all.firstOrNull { it.id == value }?.label ?: "本机自定义值"
    id == "layout_mode" -> LayoutMode.entries.firstOrNull { it.name == value }?.label ?: "本机布局"
    id == "interface_scale" || id == "player_volume" -> "$value%"
    id == "playback_speed" -> "$value×"
    value == "" && (id == SwipePrefsCodec.start.name || id == SwipePrefsCodec.end.name) -> "无按钮"
    value == "" -> "默认"
    backupFields[id]?.valid(value) == false -> "本机自定义值"
    id == "theme" -> themeLabel(value.toString())
    id == "font_scale" -> FontScale.of(value as Float).label
    id == "custom_seed" -> "#%06X".format((value as Int) and 0xFFFFFF)
    id == "color_source" -> ColorSource.valueOf(value.toString()).label
    id == "notification_lyrics_mode" -> NotificationLyricsMode.valueOf(value.toString()).label
    id == "blur_mode" -> BlurMode.valueOf(value.toString()).label
    id == "cover_shape" -> CoverShapeChoice.valueOf(value.toString()).label
    id == "haptic_strength" -> HapticStrength.valueOf(value.toString()).label
    id == "crossfade_mode" -> CrossfadeMode.valueOf(value.toString()).label
    id == "crossfade_animation" -> CrossfadeAnimation.valueOf(value.toString()).label
    id == "library_playlist_sort" -> LibraryPlaylistSort.valueOf(value.toString()).label
    id == "lyrics_background" -> LyricsBackgroundMode.valueOf(value.toString()).label
    id == "rhythm_intensity" -> RhythmIntensity.valueOf(value.toString()).label
    id == "lyric_visualizer_auto" -> LyricAutoSwitch.valueOf(value.toString()).label
    id == "lyric_spectrum_style" -> StageSpectrumStyle.valueOf(value.toString()).spectrumLabel
    id == "lyric_stage_backdrop" -> StageBackdropStyle.valueOf(value.toString()).backdropLabel
    id == "lyric_subline" -> LyricSubline.valueOf(value.toString()).label
    id == "poster_tint" -> PosterTint.valueOf(value.toString()).label
    id == "mini_player_target" -> MiniPlayerTarget.valueOf(value.toString()).label
    id == "tabletop_top" -> TabletopTop.valueOf(value.toString()).label
    id == "tv_progress_style" -> TvProgressStyle.valueOf(value.toString()).label
    id == "tv_now_playing" -> TvNowPlaying.valueOf(value.toString()).label
    id == "tv_qr_corner" -> TvQrCorner.valueOf(value.toString()).label
    id == "collection_view" -> if (value == "Poster") "海报墙" else "列表"
    id == "browse_style" || id == "player_style" -> SchemeStyle.valueOf(value.toString()).label
    id.startsWith("audio_quality") -> AudioQuality.entries.first { it.id == value }.displayLabel
    id == "startup_tab" || id == "hidden_tabs" -> value.toString().split(',').joinToString("、") { StartupPage.byId(it)?.label ?: it }
    id.startsWith("swipe_") -> value.toString().split(',').joinToString("、") { SwipeAction.byId(it)?.label ?: it }
    id == "tv_dock_transport" -> TvTransportAlign.byId(value.toString()).label
    id.startsWith("tv_dock_") -> value.toString().split(',').joinToString("、") { TvDockAction.byId(it)?.label ?: it }
    else -> value.toString()
}

@Composable
internal fun BackupRestoreDialog(plan: BackupPreview, onDismiss: () -> Unit, onRestore: (Set<String>) -> Unit) {
    val conflicts = remember(plan) { plan.rows.filter { it.status == BackupStatus.Conflict } }
    val additions = remember(plan) { plan.rows.filter { it.status == BackupStatus.New } }
    val kept = remember(plan) { plan.rows.filterNot { it.selectable } }
    // 分区只改变查看范围。只有主动选用备份才会把冲突加入写入集合。
    val sections = listOf(conflicts, additions, kept)
    var section by remember(plan) { mutableStateOf(sections.indexOfFirst { it.isNotEmpty() }.coerceAtLeast(0)) }
    var selected by remember(plan) { mutableStateOf(additions.map { it.id }.toSet()) }
    var confirming by remember(plan) { mutableStateOf(false) }
    val replacements = conflicts.count { it.id in selected }
    val replaceCount = "替换 $replacements"
    val addCount = "新增 " + (selected.size - replacements)
    val summary = "$replaceCount · $addCount"
    val source = plan.source?.label ?: "旧版备份"
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val large = LocalDensity.current.fontScale > 1.3f
    val noChanges = conflicts.isEmpty() && additions.isEmpty()
    RestoreWindow(onDismiss = { if (confirming) confirming = false else onDismiss() }) {
        DialogAvoidsFold()
        Surface(
            Modifier.widthIn(max = 620.dp).padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth(),
            shape = RoundedCornerShape(26.dp), color = colors.surfaceContainerLow,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = if (large) 0.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (confirming) "确认恢复设置？" else "恢复预览", Modifier.weight(1f),
                        style = type.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (!confirming) Text("$source → " + plan.target.label, style = type.labelMedium, color = colors.onSurfaceVariant)
                }
                if (!confirming && !noChanges) {
                    Row(Modifier.selectableGroup().padding(vertical = if (large) 3.dp else 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val labels = listOf("冲突", "新增", "只读")
                        val icons = listOf(Icons.Filled.SwapHoriz, Icons.Filled.Add, Icons.Filled.Lock)
                        sections.forEachIndexed { index, rows ->
                            val active = index == section
                            val shape = RoundedCornerShape(14.dp)
                            Row(
                                Modifier.weight(1f).tvFocusRing(shape, 1.02f).clip(shape)
                                    .background(if (active) colors.primary else colors.surfaceContainerHigh)
                                    .selectable(active, enabled = rows.isNotEmpty(), role = Role.Tab) { section = index }
                                    .heightIn(min = 48.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val tint = when {
                                    active -> colors.onPrimary
                                    rows.isEmpty() -> colors.onSurface.copy(alpha = 0.38f)
                                    else -> colors.onSurfaceVariant
                                }
                                if (!large) Icon(icons[index], null, Modifier.size(17.dp), tint = tint)
                                Text(labels[index] + " " + rows.size, color = tint, style = type.labelLarge)
                            }
                        }
                    }
                }
                val rows = sections[section]
                val groups = remember(rows) { rows.groupBy { it.group } }
                val changes = remember(confirming, selected, plan) {
                    if (confirming) (conflicts + additions).filter { it.id in selected } else emptyList()
                }
                key(section, confirming) {
                    LazyColumn(
                        // 分区切换时固定标签位置，避免短列表让整个弹窗上下跳动。
                        Modifier.fillMaxWidth().weight(1f, fill = !confirming && sections.count { it.isNotEmpty() } > 1),
                        contentPadding = PaddingValues(vertical = if (large) 3.dp else 6.dp),
                        verticalArrangement = Arrangement.spacedBy(if (large) 4.dp else 8.dp),
                    ) {
                        if (confirming) {
                            item {
                                Text("$summary · 保留 " + (plan.rows.size - selected.size), style = type.titleSmall, color = colors.primary)
                            }
                            items(changes, key = { it.id }) { row ->
                                val incoming = row.display(row.incoming)
                                val replace = row.status == BackupStatus.Conflict
                                BackupOption((if (replace) "替换 · " else "新增 · ") + row.label,
                                    if (replace) row.display(row.current) + " → " + incoming else incoming, null) {}
                            }
                        } else {
                            if (noChanges) item { Text("没有需要恢复的设置。", color = colors.onSurfaceVariant) }
                            for ((group, entries) in groups) {
                                item {
                                    val count = entries.count { it.id in selected }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(group.label, Modifier.weight(1f), style = type.labelLarge, color = colors.primary)
                                        if (entries.first().selectable && entries.size > 1) {
                                            val conflict = entries.first().status == BackupStatus.Conflict
                                            val clear = if (conflict) count > 0 else count == entries.size
                                            TextButton(onClick = {
                                                val ids = entries.map { it.id }.toSet()
                                                selected = if (clear) selected - ids else selected + ids
                                            }, modifier = Modifier.tvFocusRing(CircleShape)) {
                                                Text(if (conflict) {
                                                    if (clear) "本组全部保留" else "本组全部用备份"
                                                } else if (clear) "本组全不选" else "本组全选")
                                            }
                                        }
                                    }
                                }
                                items(entries, key = { it.id }) { row ->
                                    val checked = row.id in selected
                                    when (row.status) {
                                        BackupStatus.Conflict -> ConflictChoice(row, checked) { useBackup ->
                                            selected = if (useBackup) selected + row.id else selected - row.id
                                        }
                                        BackupStatus.New -> BackupOption(row.label, row.display(row.incoming), ToggleableState(checked)) {
                                            selected = if (checked) selected - row.id else selected + row.id
                                        }
                                        else -> BackupOption(row.label, row.status.label +
                                            (row.current?.let { " · " + row.display(it) } ?: ""), null) {}
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                    if (!confirming && !noChanges) {
                        Text(if (large) "$replaceCount\n$addCount" else summary, Modifier.weight(1f),
                            style = type.labelMedium, color = colors.onSurfaceVariant)
                    }
                    TextButton(onClick = { if (confirming) confirming = false else onDismiss() }, modifier = Modifier.tvFocusRing(CircleShape)) {
                        Text(if (confirming) "返回修改" else if (noChanges) "关闭" else "取消")
                    }
                    if (!noChanges) Button(
                        onClick = { if (confirming) onRestore(selected) else confirming = true },
                        enabled = selected.isNotEmpty(), modifier = Modifier.tvFocusRing(CircleShape),
                    ) { Text(if (confirming) "确认恢复" else "下一步") }
                }
            }
        }
    }
}

@Composable
private fun RestoreWindow(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    // 独立 Dialog 窗口会使用系统字号，需把应用内字号传给窗口里的文字和布局。
    val density = LocalDensity.current
    AppDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = LocalAppWindow.current.fold?.separating == true),
    ) {
        CompositionLocalProvider(LocalDensity provides density, content = content)
    }
}

@Composable
private fun ConflictChoice(row: BackupRow, useBackup: Boolean, choose: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(row.label, style = type.titleSmall, fontWeight = FontWeight.SemiBold)
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val fontScale = LocalDensity.current.fontScale
            val stack = maxWidth < 270.dp * fontScale.coerceAtLeast(1f)
            @Composable
            fun Option(backup: Boolean, modifier: Modifier) {
                val selected = backup == useBackup
                val title = if (backup) "使用备份" else "保留本机"
                val value = row.display(if (backup) row.incoming else row.current)
                val shape = RoundedCornerShape(16.dp)
                Surface(
                    modifier.tvFocusRing(shape, 1.02f).clip(shape)
                        .selectable(selected, role = Role.RadioButton) { choose(backup) }
                        .semantics { contentDescription = "${row.label}，$title，$value" },
                    shape = shape,
                    color = if (selected) colors.primaryContainer else colors.surface,
                    contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
                    border = if (selected) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant),
                ) {
                    Column(Modifier.heightIn(min = 68.dp).padding(horizontal = 12.dp, vertical = if (fontScale > 1.3f) 6.dp else 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(title, Modifier.weight(1f), style = type.labelMedium)
                            Icon(if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                null, Modifier.size(18.dp), tint = if (selected) colors.primary else colors.outline)
                        }
                        Text(value, style = type.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (stack) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Option(false, Modifier.fillMaxWidth())
                Option(true, Modifier.fillMaxWidth())
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Option(false, Modifier.weight(1f))
                Option(true, Modifier.weight(1f))
            }
        }
    }
}
