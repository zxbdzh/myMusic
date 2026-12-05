/*
 * Copyright (C) 2026  Shubham Gorai
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
// 2026-11-18 myMusic 改写：分享页照 Rush（shub39/Rush@5a952bf）的 SharePage（预览缩放到放得下、可以双指放大，
// 卡片和全屏画布各录一个图层，配色、圆角照它做过渡）和 SharePageEdit（选项：样式、配色和自定义两色、圆角、封面形状、
// 全屏；叠卡 / 封面换背景图、乱排重新打乱、随机一套）。改动：选项一直铺在预览下面（宽屏在右栏），样式是一排真卡片的
// 缩略图，形状是 7 列网格；不引 zoomable、FileKit，缩放和存图自己写；导出前等过渡停、图片取完；全部免费。
// 选句、副行、文字格式、三种设备摆法是 myMusic 自己的。
package com.mytv.mymusic.ui.player.share

import android.Manifest
import android.content.ClipData
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import com.mytv.mymusic.ui.components.AppDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.materialkolor.ktx.blend
import com.materialkolor.ktx.darken
import com.materialkolor.ktx.lighten
import com.mytv.mymusic.data.LyricStagePrefs
import com.mytv.mymusic.data.LyricSubline
import com.mytv.mymusic.data.ShareCardAspect
import com.mytv.mymusic.data.ShareCardCorners
import com.mytv.mymusic.data.ShareCardPalette
import com.mytv.mymusic.data.ShareCardShape
import com.mytv.mymusic.data.ShareCardStyle
import com.mytv.mymusic.data.SharePrefs
import com.mytv.mymusic.data.ShareTextFormat
import com.mytv.mymusic.data.Song
import com.mytv.mymusic.data.share.SHARE_AUDIO_QUALITY
import com.mytv.mymusic.data.share.ShareDefaultView
import com.mytv.mymusic.data.share.ShareLinkCheck
import com.mytv.mymusic.data.share.ShareLyricSource
import com.mytv.mymusic.data.share.ShareLyricWord
import com.mytv.mymusic.data.share.ShareMode
import com.mytv.mymusic.data.share.SharePublishDraft
import com.mytv.mymusic.data.share.SharePublishPhase
import com.mytv.mymusic.data.share.SharePublishState
import com.mytv.mymusic.data.share.WeChatShareResult
import com.mytv.mymusic.data.share.WeChatShareSender
import com.mytv.mymusic.data.share.appIconThumbnail
import com.mytv.mymusic.data.share.weChatCardDescription
import com.mytv.mymusic.data.share.weChatCardLink
import com.mytv.mymusic.data.share.weChatCardTitle
import com.mytv.mymusic.data.share.weChatEntryVisible
import com.mytv.mymusic.data.share.weChatThumbnail
import com.mytv.mymusic.data.share.shareClipRange
import com.mytv.mymusic.ui.MusicActions
import com.mytv.mymusic.ui.MusicUiState
import com.mytv.mymusic.ui.formatBytes
import com.mytv.mymusic.ui.local.LocalUploadNetwork
import com.mytv.mymusic.ui.adaptive.FoldSplit
import com.mytv.mymusic.ui.components.ConnectedToggleGroup
import com.mytv.mymusic.ui.components.ListRow
import com.mytv.mymusic.ui.components.LocalAppWindow
import com.mytv.mymusic.ui.components.Posture
import com.mytv.mymusic.ui.components.SectionLabel
import com.mytv.mymusic.ui.components.SegmentedGroup
import com.mytv.mymusic.ui.components.SwitchRow
import com.mytv.mymusic.ui.player.playerFoldSplit
import com.mytv.mymusic.ui.player.rememberSystemAnimationsOff
import com.mytv.mymusic.ui.player.stage.ColorPickerSheet
import com.mytv.mymusic.ui.player.stage.StageColors
import com.mytv.mymusic.ui.player.stage.coverSwatches
import com.mytv.mymusic.ui.player.stage.modes.RUSH_HYPNOTIC_COLORS
import com.mytv.mymusic.ui.player.stage.modes.rushGradientColors
import com.mytv.mymusic.ui.player.stage.parseHexColor
import com.mytv.mymusic.ui.player.stage.pushRecentColor
import com.mytv.mymusic.ui.player.stage.readableOn
import com.mytv.mymusic.ui.player.stage.rememberStageColors
import com.mytv.mymusic.ui.theme.LocalAppearance
import com.mytv.mymusic.ui.theme.PlayerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * 一次分享的覆盖层：选句层 ↔ 分享页，淡入淡出切换。返回键先从分享页回到选句层（选择保留），再按才退出整个分享。
 * 两页都按会话打开那一刻的种子色建 PlayerTheme，切歌后配色不漂。
 */
@Composable
internal fun ShareOverlay(
    session: ShareSession,
    state: MusicUiState,
    actions: MusicActions,
    active: State<Int>,
    currentKey: String,
    onClose: () -> Unit,
) {
    ShareFonts.attach(LocalContext.current)
    val reduceMotion = LocalAppearance.current.reduceMotion || rememberSystemAnimationsOff()
    val effects = if (reduceMotion) snap() else MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    // 列表状态放在外面：从分享页回到选句层时还停在原来的位置；长按的那句落在上面三分之一
    val pickList = remember(session) { LazyListState((session.initial - 2).coerceAtLeast(0)) }
    // 分享页自己的返回要按发布阶段给「继续等待 / 停止并退出」，所以只在选句层和片段页拦这里
    BackHandler(enabled = session.page != SharePage.Share) {
        when (session.page) {
            SharePage.Clip -> session.page = SharePage.Share
            else -> onClose()
        }
    }
    // 选句层也按会话的种子色：选句时切了歌，列表还是这首歌的词，配色也不该跟着下一首变
    PlayerTheme(seed = session.seed) {
        AnimatedContent(
            session.page,
            Modifier.fillMaxSize(),
            transitionSpec = { fadeIn(effects) togetherWith fadeOut(effects) },
            label = "sharePage",
        ) { page ->
            when (page) {
                SharePage.Pick -> LyricPickLayer(session, pickList, active, currentKey, onClose) { session.page = SharePage.Share }
                SharePage.Share -> ShareLyricsScreen(
                    session = session,
                    initialPrefs = state.share,
                    lyricStage = state.lyricStage,
                    actions = actions,
                ) { session.page = SharePage.Pick }
                SharePage.Clip -> ShareClipEditorScreen(
                    session = session,
                    durationMs = session.song.duration.coerceAtLeast(0) * 1000L,
                    actions = actions,
                    onBack = { session.page = SharePage.Share },
                    onConfirm = { session.page = SharePage.Share },
                )
            }
        }
    }
}

private enum class ShareAction { Copy, Save, Share, WeChat }

/**
 * 分享页：预览、选项、操作（复制文字、保存图片、分享）。手机上下排；宽 ≥ 600dp 左预览、右边 420dp 的选项栏，
 * 操作挪到顶栏右边（书本姿态按折痕分左右页）；桌面姿态上半屏预览、下半屏选项和操作条。
 *
 * 只有一个主出口：主按钮按「二维码目标」决定先准备卡片还是直接分享，不再让用户在
 * 「只分享图片 / 图片 + 听歌链接」之间自己拼语义。电视上不提供图片动作，只留复制链接与准备。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareLyricsScreen(
    session: ShareSession,
    initialPrefs: SharePrefs,
    lyricStage: LyricStagePrefs,
    actions: MusicActions,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val window = LocalAppWindow.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val clipboard = LocalClipboard.current
    val reduceMotion = LocalAppearance.current.reduceMotion || rememberSystemAnimationsOff()
    val song = session.song
    val isTv = window.isTv

    // 分享到微信入口：没配置 AppID 或设备没装微信时整个隐藏，不留一个点了才知道不可用的按钮
    val weChatAvailable = remember {
        weChatEntryVisible(
            isTv = isTv,
            configured = WeChatShareSender.configured,
            installed = WeChatShareSender.available(context),
        )
    }

    // 点了先改本地值再落盘，不等 DataStore 回流
    var prefs by remember { mutableStateOf(initialPrefs) }
    fun update(next: SharePrefs) {
        prefs = next
        actions.setSharePrefs { next }
    }
    fun snack(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }

    val colors = rememberStageColors(song.cover)
    val imagesState = rememberShareImages(song.cover, session.picture) {
        session.picture = null
        snack("这张图读不出来")
    }
    val images = imagesState.value
    val allRows = remember(session.lines, session.selected) { shareRows(session.lines, session.selected) }
    val withSub = prefs.translation && session.hasSubline

    // 底色、字色、圆角照 Rush 做过渡；用 Animatable 才能在导出前等它们停下
    val (bgTarget, fgTarget) = cardColors(prefs, colors)
    val bg = remember { Animatable(bgTarget) }
    val fg = remember { Animatable(fgTarget) }
    val corner = remember { Animatable(prefs.corners.px.toFloat()) }
    LaunchedEffect(bgTarget) { if (reduceMotion) bg.snapTo(bgTarget) else bg.animateTo(bgTarget, motion.fastEffectsSpec()) }
    LaunchedEffect(fgTarget) { if (reduceMotion) fg.snapTo(fgTarget) else fg.animateTo(fgTarget, motion.fastEffectsSpec()) }
    LaunchedEffect(prefs.corners) {
        val target = prefs.corners.px.toFloat()
        if (reduceMotion) corner.snapTo(target) else corner.animateTo(target, motion.fastEffectsSpec())
    }

    val durationMs = song.duration.coerceAtLeast(0) * 1000L
    // 直播/时长未知的歌做不了整曲或片段分享：没有时长就没有合法的服务端快照
    val onlineAvailable = prefs.serverUrl.isNotBlank() && durationMs > 0
    val sources = remember(session.lines) {
        session.lines.map { line ->
            ShareLyricSource(
                text = line.text,
                atMs = line.timeMs.coerceAtLeast(0),
                translation = line.sub,
                // 只带来源真实给出的逐字时间；未同步歌词这里为空
                words = line.words.map { ShareLyricWord(it.text, it.startMs, it.endMs) },
            )
        }
    }

    // 片段范围由选句推出（首句前、末句后各留 1 秒）；歌词没有时间戳时不可用
    val onlineClip = remember(session.lines, session.selected, session.synced, song.duration) {
        shareClipRange(
            starts = session.lines.map { it.timeMs },
            selected = session.selected,
            durationMs = durationMs,
            reliableTiming = session.synced,
        )
    }
    // 选句变了就重算一次待发布的片段范围；用户确认过的范围（clipSelection 与当前选句一致）保留
    LaunchedEffect(session.selected, session.synced) {
        if (!session.clipMatchesSelection) {
            val range = shareClipRange(
                starts = session.lines.map { it.timeMs },
                selected = session.selected,
                durationMs = durationMs,
                reliableTiming = session.synced,
            )
            if (range != null) {
                session.clipStartMs = range.startMs
                session.clipEndMs = range.endMs
                session.clipSelection = session.selected
            } else if (session.onlineMode == ShareMode.Clip) {
                // 时间轴消失时不能把片段发出去，退回整曲并保留说明
                session.onlineMode = ShareMode.Full
            }
        }
    }

    val clipForDraft = when {
        session.onlineMode != ShareMode.Clip -> null
        session.clipMatchesSelection -> com.mytv.mymusic.data.share.ShareClipRange(session.clipStartMs, session.clipEndMs)
        else -> onlineClip
    }
    val draft = remember(
        sources,
        session.selected,
        session.onlineMode,
        session.clipStartMs,
        session.clipEndMs,
        session.clipSelection,
        session.defaultView,
        prefs.style,
        prefs.serverUrl,
        onlineClip,
    ) {
        SharePublishDraft(
            song = song,
            style = prefs.style,
            // 分享音质是独立档（最低完整档），不跟随播放/下载的无损设置
            quality = SHARE_AUDIO_QUALITY,
            lines = sources,
            selectedIndexes = session.selected,
            durationMs = durationMs,
            // 片段范围不成立时退回整曲，避免带着非法快照去请求服务端
            mode = if (session.onlineMode == ShareMode.Clip && clipForDraft == null) ShareMode.Full else session.onlineMode,
            clip = clipForDraft,
            // 服务端的 cardSquare 指听歌页卡片 1:1；Android 的全屏是 9:16 画布，不是一回事
            cardSquare = false,
            defaultView = session.defaultView,
            // origin 参与本地状态键：换服务后旧链接不能当成新服务的结果
            serverUrl = prefs.serverUrl,
        )
    }
    val publishKey = remember(draft) { draft.contentKey() }
    val publishStates by remember { actions.sharePublishStates() }.collectAsState()
    val publish = publishStates[publishKey] ?: SharePublishState(snapshotKey = publishKey)
    val onlineReadyUrl = publish.url.takeIf { publish.phase == SharePublishPhase.Ready }
    val availableQrTargets = remember(onlineAvailable, session.link) {
        qrTargetOptions(onlineAvailable, session.link.isNotBlank())
    }

    // 二维码目标默认值：配置了服务默认在线链接，否则原曲，都没有就不放。
    // 用户手动选过就尊重；只有当前选择不可用（例如换了服务地址）时才退到还能用的目标。
    LaunchedEffect(availableQrTargets) {
        if (session.qrTarget in availableQrTargets) return@LaunchedEffect
        session.qrTarget = if (!session.qrTargetPinned) {
            defaultQrTarget(onlineAvailable, session.link.isNotBlank())
        } else {
            if (session.link.isNotBlank()) ShareQrTarget.Song else ShareQrTarget.Off
        }
    }
    val qrUrl = qrUrlFor(session.qrTarget, session.link, onlineReadyUrl.orEmpty())

    // 进页面先问一次服务端：同一份内容已发布过就直接显示原链接
    LaunchedEffect(publishKey, prefs.serverUrl) {
        if (onlineAvailable && !publish.busy && publish.phase != SharePublishPhase.Ready) {
            actions.restoreShare(draft)
        }
    }

    val playerColors = PlayerCardColors(
        surface = scheme.surface,
        text = scheme.onSurface,
        accent = scheme.primary,
        glow = if (prefs.palette == ShareCardPalette.Player) colors.coverVibrant else bg.value,
        track = scheme.secondaryContainer,
    )
    val look = cardLook(prefs.style, prefs, bg.value, fg.value, corner.value, withSub, playerColors)
    val data = ShareCardData(song.title, song.artist, rowsForStyle(prefs.style, allRows), session.messySeed, qrUrl)
    val canvasColor = bg.value.blend(scheme.surface, 0.5f)
    val cardLayer = rememberGraphicsLayer()
    val canvasLayer = rememberGraphicsLayer()
    // 一次用户操作只产生一次外部动作（打开系统面板 / 写相册）：
    // 连点第二下在重组之前就被这道闸挡掉，不会弹出两个面板或存出两张图。
    val gate = remember { ShareActionGate() }
    var busy by remember { mutableStateOf<ShareAction?>(null) }
    // 「复制文字」按文字格式给：纯文本操作，不涉及卡片二维码目标
    val copyLink = when {
        prefs.textFormat != ShareTextFormat.WithLink -> session.link
        onlineReadyUrl != null -> onlineReadyUrl
        onlineAvailable -> ""
        else -> session.link
    }
    val copyText = shareText(allRows, withSub, prefs.textFormat, song.title, song.artist, copyLink)
    // 分享文字按二维码目标统一：卡片上放什么码，文字里就带什么链接
    val targetText = shareTextForTarget(
        target = session.qrTarget,
        rows = allRows,
        withSub = withSub,
        format = prefs.textFormat,
        title = song.title,
        artist = song.artist,
        songLink = session.link,
        onlineUrl = onlineReadyUrl.orEmpty(),
    )
    // 上传的永远是整曲（服务端负责裁片段），所以字节按真实整曲文件给，不按片段比例估
    val sizeLabel = if (song.size > 0L) formatBytes(song.size) else "大小未知"
    val onlineDuration = when (session.onlineMode) {
        ShareMode.Full -> {
            val seconds = song.duration.coerceAtLeast(0)
            "整曲 · 时长 ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
        }

        ShareMode.Clip -> clipForDraft?.let {
            "片段 ${clock(it.startMs)} – ${clock(it.endMs)} · ${clock(it.durationMs)}"
        } ?: "片段"
    }
    val qualityLabel = "分享音质：${SHARE_AUDIO_QUALITY.preferenceLabel}（独立于播放设置，默认省流）"

    /**
     * 在线二维码就绪前不导出：保存到相册或分享出去的图片不能是空码。
     * 已经在发布就等它，还没开始就先启动（查复用 → 准备 → 上传 → 服务端处理）。
     */
    suspend fun awaitOnlineQr(): Boolean {
        if (onlineReadyUrl != null) return true
        if (!onlineAvailable) return false
        val current = publishStates[publishKey]
        if (current == null || current.canPublish) actions.publishShare(draft)
        val settled = withTimeoutOrNull(SHARE_QR_WAIT_MS) {
            actions.sharePublishStates()
                .mapNotNull { it[publishKey] }
                .first { it.phase == SharePublishPhase.Ready || it.phase == SharePublishPhase.Failed }
        }
        return settled?.phase == SharePublishPhase.Ready && settled.url.isNotBlank()
    }

    fun export(kind: ShareAction, textOverride: String? = null) {
        if (!gate.tryEnter()) return
        busy = kind
        scope.launch {
            try {
                // 卡片二维码目标是在线链接时，先等链接真的就绪，避免存出一张没有码的图
                if (session.qrTarget == ShareQrTarget.Listen && onlineReadyUrl == null) {
                    snack("正在准备听歌链接，好了就导出…")
                }
                if (session.qrTarget == ShareQrTarget.Listen && !awaitOnlineQr()) {
                    snack("听歌链接还没准备好，卡片二维码先不出")
                    return@launch
                }
                // 状态刚变就绪时，图层要等重组 + 重绘才画上新二维码；多等两帧再抓图
                withFrameNanos { }
                withFrameNanos { }
                snapshotFlow { bg.isRunning || fg.isRunning || corner.isRunning }.first { !it }
                snapshotFlow { imagesState.value.ready }.first { it }
                val bitmap = captureLayer(if (prefs.fullScreen && !prefs.style.mygo) canvasLayer else cardLayer)
                if (bitmap == null) {
                    snack("卡片还没画好，稍等再试")
                    return@launch
                }
                val name = shareFileName(song.title, song.artist, System.currentTimeMillis())
                if (kind == ShareAction.Save) {
                    if (saveToGallery(context, bitmap, name) != null) snack("已保存到相册 Pictures/$SHARE_ALBUM") else snack("保存失败")
                } else {
                    val file = writeShareCache(context, bitmap, name)
                    runCatching { context.startActivity(shareImageIntent(context, file, textOverride ?: targetText)) }
                        .onFailure { snack("没有能分享图片的应用") }
                }
            } finally {
                busy = null
                gate.leave()
            }
        }
    }
    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) export(ShareAction.Save) else snack("没有存储权限，图片没存上；可以用「分享」发给自己")
    }
    val onSave = {
        val needs = Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needs) storage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else export(ShareAction.Save)
    }
    val onCopy: () -> Unit = {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("歌词", copyText)))
            // Android 13 起系统自己会弹「已复制」
            if (Build.VERSION.SDK_INT < 33) snack("已复制 ${session.selected.size} 句歌词")
        }
    }

    // 蜂窝网络上传大文件前二次确认；确认后才真正开始
    var confirmMetered by remember { mutableStateOf(false) }
    // 退出确认：准备/上传中要能明确选「继续等待」还是「停止并退出」
    var exitPrompt by remember { mutableStateOf(false) }

    fun requestPublish() {
        if (!onlineAvailable) {
            snack("这首没有可用时长，暂时不能准备在线分享卡片")
            return
        }
        if (publish.busy || publish.phase == SharePublishPhase.Ready) return
        if (LocalUploadNetwork.metered(context)) confirmMetered = true else actions.publishShare(draft)
    }

    /**
     * 领取听歌链接前的统一确认：已撤销/过期的地址不能交出去，网络原因也不贸然当成失效。
     * 分享按钮和「在线听歌」区的复制入口都走这里，避免某条路径把失效链接发出去。
     */
    fun withVerifiedLink(url: String, shareId: String, onValid: suspend (String) -> Unit) {
        scope.launch {
            when (actions.verifyShareLink(publishKey, shareId, url)) {
                ShareLinkCheck.Valid -> onValid(url)
                ShareLinkCheck.Invalid -> snack("听歌链接已失效，请重新生成一条")
                ShareLinkCheck.Unknown -> snack("暂时无法确认听歌链接，稍后再试")
            }
        }
    }

    /**
     * 把已就绪的听歌链接放进剪贴板；复制前先确认链接还有效。
     * 普通「复制文字」不走这里：那只是歌词文本，不依赖发布状态。
     */
    fun copyOnlineLink() {
        val state = publishStates[publishKey] ?: publish
        if (state.url.isBlank()) return
        withVerifiedLink(state.url, state.shareId) { url ->
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("听歌链接", url)))
            // Android 13 起系统自己会弹「已复制」，不再叠一层
            if (Build.VERSION.SDK_INT < 33) snack("已复制听歌链接")
        }
    }

    /** 主按钮：没就绪先准备卡片，就绪后按二维码目标把图片和文字交给系统。 */
    fun onPrimary() {
        when (sharePrimaryAction(publish.busy, publish.phase == SharePublishPhase.Processing, session.qrTarget == ShareQrTarget.Listen, onlineReadyUrl != null)) {
            SharePrimaryAction.Prepare -> requestPublish()

            SharePrimaryAction.Share -> {
                // 电视上没有图片出口，主按钮就是「复制听歌链接」
                if (isTv) {
                    if ((publishStates[publishKey] ?: publish).url.isBlank()) {
                        snack("先在设置 › 在线分享里配置分享服务")
                    } else {
                        copyOnlineLink()
                    }
                    return
                }
                if (session.qrTarget != ShareQrTarget.Listen) {
                    export(ShareAction.Share, targetText)
                    return
                }
                // 在线目标：先确认链接还有效，失效的地址不能跟着图片发出去
                val state = publishStates[publishKey] ?: publish
                if (state.url.isBlank()) {
                    requestPublish()
                    return
                }
                withVerifiedLink(state.url, state.shareId) { url ->
                    export(ShareAction.Share, shareTextForTarget(
                        target = ShareQrTarget.Listen,
                        rows = allRows,
                        withSub = withSub,
                        format = prefs.textFormat,
                        title = song.title,
                        artist = song.artist,
                        songLink = session.link,
                        onlineUrl = url,
                    ))
                }
            }

            // 停止会真正取消传输，且不转后台
            SharePrimaryAction.Stop -> actions.cancelSharePublish(draft)

            SharePrimaryAction.Waiting -> snack("服务端还在处理，稍等一会儿就出链接")
        }
    }

    /**
     * 微信卡片发的是网页链接，不是图片：链接沿用二维码目标。
     * 选了在线听歌就必须等链接就绪并验活，不能退到原曲偷偷发出去；
     * 选了原曲/关闭二维码时用原曲链接，原曲没有可用地址才回退到已就绪的在线链接。
     */
    fun sendToWeChat() {
        if (!gate.tryEnter()) return
        busy = ShareAction.WeChat
        scope.launch {
            try {
                val onlineOnly = session.qrTarget == ShareQrTarget.Listen
                val state = publishStates[publishKey] ?: publish
                if (onlineOnly) {
                    if (onlineReadyUrl == null || state.url.isBlank()) {
                        snack("先在「在线听歌」里准备卡片，链接好了再发微信")
                        return@launch
                    }
                    // 和复制/分享同一道校验：已撤销或过期的地址不能进微信聊天
                    when (actions.verifyShareLink(publishKey, state.shareId, state.url)) {
                        ShareLinkCheck.Invalid -> {
                            snack("听歌链接已失效，请重新生成一条")
                            return@launch
                        }

                        ShareLinkCheck.Unknown -> {
                            snack("暂时无法确认听歌链接，稍后再试")
                            return@launch
                        }

                        ShareLinkCheck.Valid -> Unit
                    }
                }
                val url = weChatCardLink(session.link, onlineReadyUrl, onlineOnly)
                if (url == null) {
                    snack("这首歌没有能发给微信的网页链接")
                    return@launch
                }
                // 缩略图优先用卡片同一张封面；没有封面就画应用图标，不让卡片空着
                val thumb = withContext(Dispatchers.Default) {
                    images.art?.asAndroidBitmap()?.let(::weChatThumbnail) ?: appIconThumbnail(context)
                }
                val result = WeChatShareSender.shareToSession(
                    context = context,
                    url = url,
                    title = weChatCardTitle(song.title, song.artist),
                    description = weChatCardDescription(song.artist),
                    thumb = thumb,
                )
                snack(
                    when (result) {
                        WeChatShareResult.Dispatched -> "已打开微信，选择聊天发送"
                        WeChatShareResult.NotConfigured -> "还没有配置微信 AppID"
                        WeChatShareResult.NotInstalled -> "没有安装微信"
                        WeChatShareResult.UnsupportedVersion -> "微信版本太低，无法分享卡片"
                        WeChatShareResult.InvalidLink -> "这个链接不能发给微信"
                        WeChatShareResult.Failed -> "没能打开微信，稍后再试"
                    },
                )
            } finally {
                busy = null
                gate.leave()
            }
        }
    }

    val primary = sharePrimaryAction(
        busy = publish.busy,
        processing = publish.phase == SharePublishPhase.Processing,
        needsOnline = session.qrTarget == ShareQrTarget.Listen,
        onlineReady = onlineReadyUrl != null,
    )
    val buttons = ShareButtons(
        busy = busy,
        canExport = images.ready,
        primary = primary,
        isTv = isTv,
        weChatAvailable = weChatAvailable,
        onCopy = onCopy,
        onSave = onSave,
        onWeChat = ::sendToWeChat,
        onPrimary = ::onPrimary,
    )
    val onRandom = {
        // 随机会换卡片样式（进服务端模板），传输中换样式会让正在上传的任务失联
        if (publish.busy) {
            snack("等这次准备完再换样式")
        } else {
            update(randomLook(prefs, Random.Default))
            session.messySeed++
            session.paletteBeforeBrat = null
        }
    }

    /**
     * 退出语义按阶段分开：没准备就直接退；本机还在传输时给「继续等待 / 停止并退出」，
     * 停止才是真的取消，不把导航退出当成偷偷转后台；服务器接管后只能选择不再等。
     */
    fun requestClose() {
        when {
            publish.transferable || publish.phase == SharePublishPhase.Processing -> exitPrompt = true
            else -> onBack()
        }
    }
    BackHandler { requestClose() }

    // 预览里的卡片要随时录进图层（导出读图层），三种布局都只放一份
    // 二维码位置是这一次分享的编辑状态：换样式/比例后卡片高度变了，回到默认位重新避让
    LaunchedEffect(prefs.style, prefs.aspect) { session.qrOffset = null }
    val preview: @Composable (Modifier) -> Unit = { modifier ->
        SharePreview(
            prefs,
            look,
            data,
            images,
            canvasColor,
            cardLayer,
            canvasLayer,
            session.qrOffset,
            { session.qrOffset = it },
            modifier,
        )
    }
    var editingColor by remember { mutableStateOf<Boolean?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) session.picture = uri
    }
    val options: @Composable (Dp, Modifier) -> Unit = { thumbWidth, modifier ->
        ShareOptions(
            prefs = prefs,
            session = session,
            subline = lyricStage.subline,
            thumbWidth = thumbWidth,
            modifier = modifier,
            thumb = { style ->
                ThumbCard(style, prefs, session, allRows, colors, playerColors, images, withSub, qrUrl)
            },
            onChange = ::update,
            onPickPicture = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onEditColor = { editingColor = it },
            publish = publish,
            onlineConfigured = onlineAvailable,
            onlineUnavailableNote = if (prefs.serverUrl.isNotBlank() && !onlineAvailable) {
                "这首没有可用时长（例如直播），暂时不能生成在线听歌链接。"
            } else {
                null
            },
            onlineClipAvailable = onlineClip != null,
            onlineDuration = onlineDuration,
            onlineSize = sizeLabel,
            onlineQuality = qualityLabel,
            isTv = isTv,
            onlineMode = session.onlineMode,
            defaultView = session.defaultView,
            onDefaultView = { session.defaultView = it },
            onOnlineMode = { mode ->
                if (!publish.busy) session.onlineMode = mode
            },
            onAdjustClip = { session.page = SharePage.Clip },
            onPublish = { requestPublish() },
            onStop = { actions.cancelSharePublish(draft) },
            // 「在线听歌」区的复制入口：和主按钮用同一条验证，失效链接不会进剪贴板
            onCopyLink = { copyOnlineLink() },
            qrOptions = availableQrTargets,
            qrTarget = session.qrTarget,
            onQrTarget = {
                // 用户手动选过就锁定，配置变化也不再改他的选择
                session.qrTargetPinned = true
                session.qrTarget = it
            },
            qrUsesListen = session.qrTarget == ShareQrTarget.Listen,
            qrListenReady = onlineReadyUrl != null,
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(scheme.surface)
            // 不透明的整页：空白处的点按也挡住，下面的播放页收不到
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val insets = WindowInsets.safeDrawing
            val tabletopSplit = if (window.posture == Posture.Tabletop) {
                playerFoldSplit(
                    window.fold, insets, density, direction, constraints.maxWidth, constraints.maxHeight,
                    minSegment = with(density) { ShareTabletopMinHalf.toPx() },
                )?.takeIf { !it.vertical }
            } else {
                null
            }
            val bookSplit = if (window.posture == Posture.Book) {
                playerFoldSplit(window.fold, insets, density, direction, constraints.maxWidth, constraints.maxHeight)?.takeIf { it.vertical }
            } else {
                null
            }
            val layout = shareLayoutOf(maxWidth.value.toInt(), tabletopSplit != null)
            when (layout) {
                ShareLayout.Phone -> Column(Modifier.fillMaxSize()) {
                    ShareTopBar(::requestClose, onRandom, null, isTv, weChat = buttons)
                    preview(Modifier.fillMaxWidth().fillMaxHeight(0.42f).padding(12.dp))
                    options(66.dp, Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
                    // 手机底部再放微信会挤成四个按钮，微信入口已经在这个布局的顶栏里
                    ActionBar(buttons, isTv, Modifier.fillMaxWidth().background(scheme.surfaceContainerLow).padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 16.dp), showWeChat = false)
                }
                ShareLayout.TwoPane -> Column(Modifier.fillMaxSize()) {
                    ShareTopBar(::requestClose, onRandom, buttons, isTv, weChat = buttons)
                    TwoPaneBody(bookSplit, preview) { modifier -> options(96.dp, modifier) }
                }
                ShareLayout.Tabletop -> TabletopBody(tabletopSplit!!, ::requestClose, onRandom, buttons, isTv, preview, options)
            }
            SnackbarHost(
                snackbar,
                when (layout) {
                    ShareLayout.Phone -> Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp)
                    ShareLayout.TwoPane -> Modifier.align(Alignment.BottomEnd).padding(24.dp).widthIn(max = 360.dp)
                    ShareLayout.Tabletop -> Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp)
                },
            )
        }
    }

    if (exitPrompt) {
        val transferable = publish.transferable
        AlertDialog(
            onDismissRequest = { exitPrompt = false },
            title = { Text(if (transferable) "还在准备分享卡片" else "服务端还在处理") },
            text = {
                Text(
                    if (transferable) {
                        "现在返回选句会停止这次上传，不会转到后台继续。也可以继续等它准备好。"
                    } else {
                        "可以返回选句。服务器可能继续处理，也不会自动撤销；" +
                            "下次进来仍会先查有没有同一份内容，不用重新准备。"
                    },
                )
            },
            confirmButton = { TextButton(onClick = { exitPrompt = false }) { Text("继续等待") } },
            dismissButton = {
                TextButton(onClick = {
                    exitPrompt = false
                    if (transferable) actions.cancelSharePublish(draft)
                    onBack()
                }) { Text(if (transferable) "停止并返回" else "返回选句") }
            },
        )
    }

    if (confirmMetered) {
        AlertDialog(
            onDismissRequest = { confirmMetered = false },
            title = { Text("使用移动网络上传？") },
            text = {
                Text(
                    "当前网络按流量计费，这次要上传整曲，约 $sizeLabel。上传期间请留在分享页；" +
                        "想省流量可以连上 Wi-Fi 再准备分享卡片。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmMetered = false
                    actions.publishShare(draft)
                }) { Text("继续上传") }
            },
            dismissButton = {
                TextButton(onClick = { confirmMetered = false }) { Text("取消") }
            },
        )
    }

    editingColor?.let { editingText ->
        val before = remember(editingText) { prefs }
        val background = Color(prefs.customBackground)
        val content = Color(prefs.customContent)
        ColorPickerSheet(
            title = if (editingText) "文字色" else "背景色",
            subtitle = "分享卡片 · 自定义配色",
            initial = if (editingText) content else background,
            background = background,
            text = content,
            editingText = editingText,
            pairs = true,
            coverSwatches = coverSwatches(colors),
            recent = lyricStage.recentColors.mapNotNull(::parseHexColor),
            stageBeside = window.widthDp >= 600,
            chromeHint = false,
            onChange = { color -> prefs = prefs.withCustom(editingText, color) },
            onAutoText = { color -> prefs = prefs.copy(customContent = color.toArgb()) },
            onDone = { color ->
                val done = prefs.withCustom(editingText, color)
                update(done)
                actions.setLyricStage { it.copy(recentColors = pushRecentColor(it.recentColors, color)) }
                editingColor = null
            },
            onCancel = {
                prefs = before
                editingColor = null
            },
        )
    }
}


private fun clock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

private fun SharePrefs.withCustom(text: Boolean, color: Color): SharePrefs =
    if (text) copy(customContent = color.toArgb()) else copy(customBackground = color.toArgb())

/** 配色对应的底色、字色：鲜艳 / 柔和是封面色（Rush 的 dominant / muted），播放页是 PlayerTheme 的表面色和文字色。 */
private fun cardColors(prefs: SharePrefs, colors: StageColors): Pair<Color, Color> = when (prefs.palette) {
    ShareCardPalette.Vibrant -> colors.coverVibrant to colors.onCoverVibrant
    ShareCardPalette.Muted -> colors.coverMuted to colors.onCoverMuted
    ShareCardPalette.Player -> colors.surface to colors.text
    ShareCardPalette.Custom -> Color(prefs.customBackground) to Color(prefs.customContent)
}

private fun cardLook(
    style: ShareCardStyle,
    prefs: SharePrefs,
    container: Color,
    content: Color,
    corner: Float,
    withSub: Boolean,
    player: PlayerCardColors,
) = ShareCardLook(
    style = style,
    container = container,
    content = content,
    corner = corner.dp,
    artShape = prefs.shape.toShape(),
    translation = withSub,
    player = player,
    // Rush 分享卡这里是 darken(1)，歌词页背景是 darken(2)
    hypnotic = rushGradientColors(container.lighten(2f), container.darken(1f), RUSH_HYPNOTIC_COLORS),
    aspect = prefs.aspect,
)

/** 样式条里的一张缩略卡：真卡片，按当前选项（目标值，不跟过渡），不录制。 */
@Composable
private fun ThumbCard(
    style: ShareCardStyle,
    prefs: SharePrefs,
    session: ShareSession,
    rows: List<ShareRow>,
    colors: StageColors,
    player: PlayerCardColors,
    images: ShareImages,
    withSub: Boolean,
    qrUrl: String?,
) {
    val (bg, fg) = cardColors(prefs, colors)
    val look = cardLook(style, prefs, bg, fg, prefs.corners.px.toFloat(), withSub, player)
    val data = ShareCardData(session.song.title, session.song.artist, rowsForStyle(style, rows), session.messySeed, qrUrl)
    ScaledToFit(allowUpscale = true) {
        CardPixels { ShareCard(data, look, images) }
    }
}

// ---------- 预览 ----------

/**
 * 卡片预览：缩放到放得下（全屏画布不放大），双指放大 1–4 倍、平移夹在内容范围内、双击复位，换样式或开关全屏时复位。
 * 缩放都在录制之外（Rush 原话：ScaledToFit 在摆放时缩放，不影响录进图层的内容）。
 * [qrOffset] / [onQrOffset] 是二维码在卡片里的位置：手指按在二维码上拖动，位置写回会话，预览和导出一致。
 */
@Composable
private fun SharePreview(
    prefs: SharePrefs,
    look: ShareCardLook,
    data: ShareCardData,
    images: ShareImages,
    canvasColor: Color,
    cardLayer: GraphicsLayer,
    canvasLayer: GraphicsLayer,
    qrOffset: Offset?,
    onQrOffset: (Offset) -> Unit,
    modifier: Modifier,
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(prefs.style, prefs.fullScreen) {
        zoom = 1f
        offset = Offset.Zero
    }
    Box(
        modifier
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    zoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                    val maxX = size.width * (zoom - 1f) / 2f
                    val maxY = size.height * (zoom - 1f) / 2f
                    offset = Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    zoom = 1f
                    offset = Offset.Zero
                })
            }
            .semantics { contentDescription = "卡片预览，双指放大，双击复位，二维码可以拖动" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = offset.x
                translationY = offset.y
            },
        ) {
            ScaledToFit(allowUpscale = !prefs.fullScreen) {
                CardPixels {
                    // 新五款自带固定画幅，不再套 9:16 画布
                    ShareCanvas(prefs.fullScreen && !prefs.style.mygo, canvasColor, canvasLayer) {
                        ShareCard(data, look, images, Modifier.recordInto(cardLayer), qrOffset, onQrOffset)
                    }
                }
            }
        }
    }
}

// ---------- 三种布局 ----------

@Composable
private fun ShareTopBar(
    onBack: () -> Unit,
    onRandom: () -> Unit,
    buttons: ShareButtons?,
    isTv: Boolean,
    // 手机布局的顶栏没有其它按钮，但微信入口要放在这里；两栏布局复用同一个对象
    weChat: ShareButtons? = null,
) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回选句") }
        Text(
            "分享歌词",
            Modifier.weight(1f).padding(start = 4.dp),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
        )
        IconButton(onClick = onRandom) { Icon(Icons.Filled.Casino, "随机换一套") }
        // 微信卡片是链接分享，和「分享图片」并列，但只在设备装好微信时出现
        if (weChat?.weChatAvailable == true) {
            TextButton(onClick = weChat.onWeChat, enabled = weChat.busy == null) {
                ActionLabel(Icons.Filled.Chat, "微信", weChat.busy == ShareAction.WeChat)
            }
        }
        if (buttons != null) {
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = buttons.onCopy, enabled = buttons.busy == null) {
                ActionLabel(Icons.Filled.ContentCopy, "复制文字", buttons.busy == ShareAction.Copy)
            }
            // 电视没有合适的图片接收方：只保留听歌链接入口
            if (!isTv) {
                TextButton(onClick = buttons.onSave, enabled = buttons.busy == null && buttons.canExport) {
                    ActionLabel(Icons.Filled.Save, "保存图片", buttons.busy == ShareAction.Save)
                }
            }
            Button(
                onClick = buttons.onPrimary,
                enabled = buttons.primaryEnabled,
                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
            ) {
                ActionLabel(buttons.primaryIcon, buttons.primaryLabel, buttons.busy == ShareAction.Share)
            }
        }
    }
}

/**
 * 分享页的操作按钮。只有一个主出口：它同时承担「准备分享卡片」（未就绪）和「分享」（就绪），
 * 传输中变成「停止」，服务端接管后是「等待服务端」。
 */
private class ShareButtons(
    val busy: ShareAction?,
    val canExport: Boolean,
    val primary: SharePrimaryAction,
    val isTv: Boolean,
    val weChatAvailable: Boolean,
    val onCopy: () -> Unit,
    val onSave: () -> Unit,
    val onWeChat: () -> Unit,
    val onPrimary: () -> Unit,
) {
    /** 主按钮文字：电视上没有图片出口，「分享」实际是复制听歌链接。 */
    val primaryLabel: String
        get() = if (isTv && primary == SharePrimaryAction.Share) "复制听歌链接" else primary.label

    val primaryIcon: androidx.compose.ui.graphics.vector.ImageVector
        get() = when (primary) {
            SharePrimaryAction.Stop -> Icons.Filled.Close
            else -> Icons.Filled.Share
        }

    val primaryEnabled: Boolean
        get() = when (primary) {
            // 准备卡片不依赖预览画完；停止任何时候都能点
            SharePrimaryAction.Prepare, SharePrimaryAction.Stop -> true
            SharePrimaryAction.Waiting -> true
            SharePrimaryAction.Share -> busy == null && (isTv || canExport)
        }
}

@Composable
private fun ActionLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, busy: Boolean) {
    if (busy) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    } else {
        Icon(icon, null, Modifier.size(18.dp))
    }
    Spacer(Modifier.width(6.dp))
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** 手机、桌面姿态底部的操作条：复制文字、保存图片（tonal）、分享（实心）。电视上只留文字与听歌链接。 */
@Composable
private fun ActionBar(buttons: ShareButtons, isTv: Boolean, modifier: Modifier, showWeChat: Boolean = true) {
    val padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = buttons.onCopy, enabled = buttons.busy == null, modifier = Modifier.weight(1f), contentPadding = padding) {
            ActionLabel(Icons.Filled.ContentCopy, "复制文字", buttons.busy == ShareAction.Copy)
        }
        if (!isTv) {
            FilledTonalButton(
                onClick = buttons.onSave,
                enabled = buttons.busy == null && buttons.canExport,
                modifier = Modifier.weight(1f),
                contentPadding = padding,
            ) {
                ActionLabel(Icons.Filled.Save, "保存图片", buttons.busy == ShareAction.Save)
            }
        }
        if (buttons.weChatAvailable && showWeChat) {
            FilledTonalButton(
                onClick = buttons.onWeChat,
                enabled = buttons.busy == null,
                modifier = Modifier.weight(1f),
                contentPadding = padding,
            ) {
                ActionLabel(Icons.Filled.Chat, "微信", buttons.busy == ShareAction.WeChat)
            }
        }
        Button(
            onClick = buttons.onPrimary,
            enabled = buttons.primaryEnabled,
            modifier = Modifier.weight(1f),
            contentPadding = padding,
        ) {
            ActionLabel(buttons.primaryIcon, buttons.primaryLabel, buttons.busy == ShareAction.Share)
        }
    }
}

/**
 * 两栏：左边预览、右边 420dp 的选项栏（圆角 28dp、surfaceContainerLow）。书本姿态（[book]）按折痕分：
 * 预览占左页、选项栏占右页（宽度就是右页减 12dp），都不跨折痕。
 */
@Composable
private fun ColumnScope.TwoPaneBody(
    book: FoldSplit?,
    preview: @Composable (Modifier) -> Unit,
    options: @Composable (Modifier) -> Unit,
) {
    val density = LocalDensity.current
    Row(Modifier.weight(1f).fillMaxWidth()) {
        if (book != null) {
            val left = with(density) { book.firstEnd.toDp() }
            val gap = with(density) { (book.secondStart - book.firstEnd).toDp() }
            val right = with(density) { book.secondSize.toDp() }
            preview(Modifier.width(left).fillMaxHeight().padding(24.dp))
            Spacer(Modifier.width(gap))
            OptionsPane(right, options)
        } else {
            preview(Modifier.weight(1f).fillMaxHeight().padding(24.dp))
            OptionsPane(420.dp + 12.dp, options)
        }
    }
}

@Composable
private fun RowScope.OptionsPane(width: Dp, options: @Composable (Modifier) -> Unit) {
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .padding(end = 12.dp, bottom = 12.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        options(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp))
    }
}

/** 桌面姿态：上半屏顶栏 + 预览（立着看），下半屏选项 + 操作条（平放着点），折痕两侧什么都不放。 */
@Composable
private fun TabletopBody(
    split: FoldSplit,
    onBack: () -> Unit,
    onRandom: () -> Unit,
    buttons: ShareButtons,
    isTv: Boolean,
    preview: @Composable (Modifier) -> Unit,
    options: @Composable (Dp, Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val top = with(density) { split.firstEnd.toDp() }
    val gap = with(density) { (split.secondStart - split.firstEnd).toDp() }
    val bottom = with(density) { split.secondSize.toDp() }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().height(top)) {
            ShareTopBar(onBack, onRandom, null, isTv)
            preview(Modifier.weight(1f).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
        }
        Spacer(Modifier.height(gap))
        Column(Modifier.fillMaxWidth().height(bottom).padding(top = 10.dp)) {
            options(80.dp, Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp))
            ActionBar(buttons, isTv, Modifier.fillMaxWidth().height(72.dp).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 16.dp, vertical = 12.dp))
        }
    }
}

// ---------- 选项 ----------

/**
 * 选项区（三种布局共用，顺序照稿子）：样式缩略图一排 → 用句提示 → 配色（自定义时两个色块）→ 卡片圆角 → 封面形状 →
 * 全屏 9:16、背景图（叠卡 / 封面）、重新打乱（乱排）、副行（有翻译或罗马音时）、文字格式 → 卡片二维码。
 */
@Composable
private fun ShareOptions(
    prefs: SharePrefs,
    session: ShareSession,
    subline: LyricSubline,
    thumbWidth: Dp,
    modifier: Modifier,
    thumb: @Composable (ShareCardStyle) -> Unit,
    onChange: (SharePrefs) -> Unit,
    onPickPicture: () -> Unit,
    onEditColor: (text: Boolean) -> Unit,
    publish: com.mytv.mymusic.data.share.SharePublishState,
    onlineConfigured: Boolean,
    onlineUnavailableNote: String?,
    onlineClipAvailable: Boolean,
    onlineDuration: String,
    onlineSize: String,
    onlineQuality: String,
    isTv: Boolean,
    onlineMode: ShareMode,
    defaultView: ShareDefaultView,
    onDefaultView: (ShareDefaultView) -> Unit,
    onOnlineMode: (ShareMode) -> Unit,
    onAdjustClip: () -> Unit,
    onPublish: () -> Unit,
    onStop: () -> Unit,
    // 复制听歌链接：调用方内部先确认链接有效，这里只传动作
    onCopyLink: () -> Unit,
    qrOptions: List<ShareQrTarget>,
    qrTarget: ShareQrTarget,
    onQrTarget: (ShareQrTarget) -> Unit,
    qrUsesListen: Boolean,
    qrListenReady: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier) {
        StyleStrip(prefs.style, thumbWidth, thumb, enabled = !publish.busy) { style ->
            val (next, memo) = applyStyle(prefs, style, session.paletteBeforeBrat)
            session.paletteBeforeBrat = memo
            onChange(next)
        }
        unusedLinesNote(prefs.style, session.selected.size)?.let { note ->
            Text(note, Modifier.padding(top = 6.dp, start = 4.dp), fontSize = 14.sp, color = scheme.onSurfaceVariant)
        }

        SectionLabel("配色")
        if (prefs.style.mygo) {
            // 五款的底色取 cardColors 的容器色：鲜艳/柔和是封面色，播放页是页面色，自定义是自选色
            Text(
                "这五款跟随当前配色混出纸面和暗底（鲜艳、柔和取封面色，播放页取页面色，自定义用自选色）；画幅固定，不跟圆角和封面形状走。",
                Modifier.padding(4.dp),
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant,
            )
            SectionLabel("卡片比例")
            ConnectedToggleGroup(
                options = ShareCardAspect.entries,
                selected = prefs.aspect,
                onSelect = { onChange(prefs.copy(aspect = it)) },
                label = { it.label },
                compact = true,
            )
        } else {
            ConnectedToggleGroup(
                options = ShareCardPalette.entries,
                selected = prefs.palette,
                onSelect = { palette ->
                    // 在粗糙卡上手动点了配色：离开粗糙卡时不再换回
                    session.paletteBeforeBrat = null
                    onChange(prefs.copy(palette = palette))
                },
                label = { it.label },
                compact = true,
            )
            if (prefs.palette == ShareCardPalette.Custom) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ColorSwatchButton("背景", Color(prefs.customBackground), Modifier.weight(1f)) { onEditColor(false) }
                    ColorSwatchButton("文字", Color(prefs.customContent), Modifier.weight(1f)) { onEditColor(true) }
                }
            }

            SectionLabel("卡片圆角")
            ConnectedToggleGroup(ShareCardCorners.entries, prefs.corners, { onChange(prefs.copy(corners = it)) }, { it.label })

            val noArt = prefs.style == ShareCardStyle.Brat
            SectionLabel(if (noArt) "封面形状 · 粗糙样式不放封面" else "封面形状") {
                Text(prefs.shape.label, fontSize = 13.sp, color = scheme.onSurfaceVariant)
            }
            ShapeGrid(prefs.shape, Modifier.alpha(if (noArt) 0.38f else 1f)) { onChange(prefs.copy(shape = it)) }
        }

        Spacer(Modifier.height(16.dp))
        val rows = buildList<@Composable (Int, Int) -> Unit> {
            // 新五款自带 3:4 / 1:1 画幅，不再套 9:16 全屏画布
            if (!prefs.style.mygo) {
                add { i, n ->
                    SwitchRow(
                        "全屏 9:16",
                        prefs.fullScreen,
                        { onChange(prefs.copy(fullScreen = it)) },
                        i,
                        n,
                        summary = "卡片放进 1080×1920 的画布，适合发动态",
                    )
                }
            }
            if (prefs.style == ShareCardStyle.Rushed || prefs.style == ShareCardStyle.AlbumArt) {
                add { i, n ->
                    val chosen = session.picture != null
                    ListRow(
                        "背景图",
                        i,
                        n,
                        onClick = { if (chosen) session.picture = null else onPickPicture() },
                        summary = if (chosen) "已换成自选图片" else "默认用封面；可以从相册换一张",
                        trailing = {
                            IconButton(onClick = { if (chosen) session.picture = null else onPickPicture() }) {
                                Icon(if (chosen) Icons.Filled.Close else Icons.Filled.Image, if (chosen) "清掉自选图片" else "从相册选一张")
                            }
                        },
                    )
                }
            }
            if (prefs.style == ShareCardStyle.Messy) {
                add { i, n ->
                    ListRow(
                        "重新打乱",
                        i,
                        n,
                        onClick = { session.messySeed++ },
                        summary = "大小写、粗细、字宽、角度、反色每个词重新随机",
                        trailing = { Icon(Icons.Filled.Casino, null, Modifier.padding(end = 12.dp), tint = scheme.onSurfaceVariant) },
                    )
                }
            }
            if (session.hasSubline) {
                add { i, n ->
                    val label = sublineLabel(subline)
                    SwitchRow(label, prefs.translation, { onChange(prefs.copy(translation = it)) }, i, n, summary = "每句下面带一行$label")
                }
            }
            // 配置了在线分享时，「链接」行可以等发布后再取听歌链接，不因为还没发布就禁用
            add { i, n -> TextFormatRow(prefs.textFormat, session.link.isNotBlank() || onlineConfigured, i, n) { onChange(prefs.copy(textFormat = it)) } }
        }
        SegmentedGroup {
            rows.forEachIndexed { i, row -> row(i, rows.size) }
        }
        if (!isTv && qrOptions.size > 1) {
            SectionLabel("卡片二维码")
            ConnectedToggleGroup(
                options = qrOptions,
                selected = qrTarget.takeIf { it in qrOptions } ?: ShareQrTarget.Off,
                onSelect = onQrTarget,
                label = { it.label },
                compact = true,
            )
            if (qrTarget == ShareQrTarget.Listen && !qrListenReady) {
                Text(
                    "先点「准备分享卡片」；链接就绪后二维码才出现在卡片上，保存图片也会等它。",
                    Modifier.padding(top = 6.dp, start = 4.dp),
                    fontSize = 11.5.sp,
                    color = scheme.onSurfaceVariant,
                )
            }
            if (qrTarget != ShareQrTarget.Off) {
                // 拖动过的位置不会自动回去；给一个明确的复位入口（预览里也可以直接再拖）
                TextButton(onClick = { session.qrOffset = null }, enabled = session.qrOffset != null) {
                    Text("二维码回到右下角", fontSize = 12.sp)
                }
                Text(
                    "在预览里按住二维码可以拖动；松手会自己避开文字。",
                    Modifier.padding(start = 4.dp),
                    fontSize = 11.5.sp,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        onlineUnavailableNote?.let { note ->
            Text(note, Modifier.padding(top = 12.dp, start = 4.dp), fontSize = 12.sp, color = scheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(16.dp))
        ShareOnlineSection(
            publish = publish,
            configured = onlineConfigured,
            clipAvailable = onlineClipAvailable,
            durationLabel = onlineDuration,
            sizeLabel = onlineSize,
            qualityLabel = onlineQuality,
            mode = onlineMode,
            defaultView = defaultView,
            qrUsesListen = qrUsesListen,
            onMode = onOnlineMode,
            onDefaultView = onDefaultView,
            onAdjustClip = onAdjustClip,
            onPublish = onPublish,
            onStop = onStop,
            onCopyLink = onCopyLink,
        )
        Spacer(Modifier.height(10.dp))
    }
}

/** 副行开关的叫法，跟着「歌词下面那一行」的设置。 */
private fun sublineLabel(subline: LyricSubline): String = when (subline) {
    LyricSubline.Translation -> "译文"
    LyricSubline.Romanization -> "罗马音"
    LyricSubline.Both -> "译文和罗马音"
}

@Composable
private fun StyleStrip(
    selected: ShareCardStyle,
    width: Dp,
    thumb: @Composable (ShareCardStyle) -> Unit,
    // 传输中锁住样式：模板进了服务端快照，换样式就是另一份内容，正在上传的任务会失联
    enabled: Boolean,
    onSelect: (ShareCardStyle) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        StyleRow(ShareCardStyle.entries.filterNot { it.mygo }, selected, width, thumb, enabled, onSelect)
        // 参考 oh my go 的五款单独成组，避免和原来的 Rush 样式混在同一排
        Text(
            "参考 oh my go",
            Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
            fontSize = 12.sp,
            color = scheme.onSurfaceVariant,
        )
        StyleRow(ShareCardStyle.entries.filter { it.mygo }, selected, width, thumb, enabled, onSelect)
    }
}

@Composable
private fun StyleRow(
    styles: List<ShareCardStyle>,
    selected: ShareCardStyle,
    width: Dp,
    thumb: @Composable (ShareCardStyle) -> Unit,
    enabled: Boolean,
    onSelect: (ShareCardStyle) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    // 所有模板放同一个横向列表，不再按来源分组
    LazyRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
    ) {
        items(styles, key = { it.name }) { style ->
            val on = style == selected
            val corner by animateDpAsState(if (on) 18.dp else 12.dp, motion.fastSpatialSpec(), label = "styleThumb")
            val shape = RoundedCornerShape(corner)
            Column(
                Modifier
                    .width(width)
                    .selectable(on, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(style) })
                    .semantics(mergeDescendants = true) { contentDescription = "${style.label}（${style.rushName}）" },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(92.dp)
                        .clip(shape)
                        .background(scheme.surfaceContainer)
                        .then(if (on) Modifier.border(2.5.dp, scheme.primary, shape) else Modifier)
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) { thumb(style) }
                Text(
                    style.label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) scheme.onSurface else scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ColorSwatchButton(label: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(24.dp),
        color = color,
        contentColor = readableOn(color),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)),
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Edit, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** 21 种封面形状，7 列 × 3 行；格子里是 58% 大小的剪影。 */
@Composable
private fun ShapeGrid(selected: ShareCardShape, modifier: Modifier, onSelect: (ShareCardShape) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ShareCardShape.entries.chunked(SHAPE_COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { shape ->
                    val on = shape == selected
                    val corner by animateDpAsState(if (on) 18.dp else 12.dp, motion.fastSpatialSpec(), label = "shapeCell")
                    val cell = RoundedCornerShape(corner)
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(cell)
                            .background(if (on) scheme.secondaryContainer else scheme.surfaceContainer)
                            .then(if (on) Modifier.border(2.dp, scheme.primary, cell) else Modifier)
                            .selectable(on, role = Role.RadioButton, onClick = { onSelect(shape) })
                            .semantics { contentDescription = shape.label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize(0.58f)
                                .background(if (on) scheme.primary else scheme.onSurfaceVariant, shape.toShape()),
                        )
                    }
                }
            }
        }
    }
}

private const val SHAPE_COLUMNS = 7

/** 文字格式：点开下拉三项；这首没有平台链接时第三项禁用。 */
@Composable
private fun TextFormatRow(format: ShareTextFormat, hasLink: Boolean, index: Int, count: Int, onSelect: (ShareTextFormat) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ListRow(
        "文字格式",
        index,
        count,
        onClick = { open = true },
        summary = "复制文字、分享时附带的文字：${format.label}",
        trailing = {
            Box {
                Icon(Icons.Filled.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                AppDropdownMenu(open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
                    ShareTextFormat.entries.forEach { option ->
                        val enabled = option != ShareTextFormat.WithLink || hasLink
                        DropdownMenuItem(
                            text = { Text(if (enabled) option.label else "${option.label}（这首没有链接）") },
                            onClick = {
                                open = false
                                onSelect(option)
                            },
                            enabled = enabled,
                        )
                    }
                }
            }
        },
    )
}

/** 等在线二维码就绪的上限：超过就明确说没准备好，不拿空码去导图。 */
private const val SHARE_QR_WAIT_MS = 10 * 60_000L
