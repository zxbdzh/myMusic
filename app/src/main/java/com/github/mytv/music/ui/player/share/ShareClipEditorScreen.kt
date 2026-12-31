package com.github.mytv.music.ui.player.share

import android.media.MediaPlayer
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import com.github.mytv.music.ui.components.Button
import androidx.compose.material3.Icon
import com.github.mytv.music.ui.components.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import com.github.mytv.music.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.music.data.share.ShareClipRange
import com.github.mytv.music.data.share.ShareMode
import com.github.mytv.music.data.share.shareClipRange
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 片段编辑页：时间轴 + 双端手柄 + 播放头 + 试听（播放 / 暂停 / 停止）+ 范围时间。
 *
 * 范围默认由选句推出（首句前、末句后各留 1 秒），拖手柄微调；歌词没有时间戳时整块不可用，
 * 只说明原因，不自动改成整曲。
 *
 * 页面里改的是本地的 [draftStartMs] / [draftEndMs]：取消或系统返回都直接丢掉，不会改动分享会话；
 * 只有「确认范围」才写回会话。这样重进编辑页不会把用户拖过的结果按选句重算覆盖。
 *
 * 试听用独立的 MediaPlayer，主播放器不受影响；离开这一页立即释放。
 */
@Composable
internal fun ShareClipEditorScreen(
    session: ShareSession,
    durationMs: Long,
    actions: com.github.mytv.music.ui.MusicActions,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val duration = durationMs.coerceAtLeast(1L)
    val available = session.synced && session.selected.isNotEmpty()

    // 进入页面时：确认过且选句没变就用会话里的范围；否则按当前选句算一次，不写回会话
    val initialRange = remember(session) {
        when {
            session.clipMatchesSelection -> ShareClipRange(session.clipStartMs, session.clipEndMs)
            available -> shareClipRange(
                starts = session.lines.map { it.timeMs },
                selected = session.selected,
                durationMs = duration,
                reliableTiming = session.synced,
            )
            else -> null
        }
    }
    var draftStartMs by remember(session) { mutableLongStateOf(initialRange?.startMs ?: 0L) }
    var draftEndMs by remember(session) { mutableLongStateOf(initialRange?.endMs ?: 0L) }
    var headMs by remember(session) { mutableLongStateOf(initialRange?.startMs ?: 0L) }

    val scope = rememberCoroutineScope()
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf("") }
    var playWhenReady by remember { mutableStateOf(false) }
    var trackWidth by remember { mutableFloatStateOf(1f) }

    fun releasePlayer() {
        playing = false
        prepared = false
        loading = false
        player?.let { media ->
            runCatching { media.stop() }
            runCatching { media.release() }
        }
        player = null
    }

    fun pausePreview() {
        val media = player ?: return
        if (prepared) {
            headMs = media.currentPosition.toLong().coerceIn(draftStartMs, draftEndMs)
            runCatching { media.pause() }
        }
        playing = false
    }

    fun stopPreview() {
        // 还在 prepareAsync 时停止：直接释放，否则准备好的那一帧仍会按 playWhenReady 开始出声
        if (loading || (player != null && !prepared)) {
            releasePlayer()
            headMs = draftStartMs
            return
        }
        pausePreview()
        headMs = draftStartMs
        if (prepared && player != null) runCatching { player?.seekTo(draftStartMs.toInt()) }
    }

    fun startPlayer(url: String) {
        releasePlayer()
        val created = MediaPlayer()
        player = created
        loading = true
        playWhenReady = true
        runCatching {
            created.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            created.setDataSource(url)
            created.setOnPreparedListener { media ->
                prepared = true
                loading = false
                media.seekTo(headMs.toInt())
                if (playWhenReady) {
                    media.start()
                    playing = true
                }
            }
            created.setOnCompletionListener {
                playing = false
                headMs = draftEndMs
            }
            created.setOnErrorListener { _, _, _ ->
                previewError = "试听失败，稍后再试"
                releasePlayer()
                true
            }
            created.prepareAsync()
        }.onFailure {
            previewError = "试听失败：${it.message.orEmpty()}"
            releasePlayer()
        }
    }

    fun togglePreview() {
        val media = player
        when {
            loading -> return
            playing -> pausePreview()
            media != null && prepared -> {
                previewError = ""
                if (headMs < draftStartMs || headMs >= draftEndMs) headMs = draftStartMs
                media.seekTo(headMs.toInt())
                media.start()
                playing = true
            }
            else -> {
                previewError = ""
                scope.launch {
                    val url = runCatching { actions.shareAudioUrl(session.song) }.getOrNull()
                    if (url.isNullOrBlank()) {
                        previewError = "拿不到这首的音频地址，换一首试试"
                        loading = false
                        return@launch
                    }
                    startPlayer(url)
                }
            }
        }
    }

    // 播放头跟着试听走；到范围末尾就停，不串到下一句
    LaunchedEffect(playing, draftEndMs) {
        while (playing) {
            val media = player
            if (media != null && prepared) {
                val position = runCatching { media.currentPosition.toLong() }.getOrDefault(headMs)
                headMs = position.coerceAtMost(draftEndMs)
                if (position >= draftEndMs) {
                    runCatching { media.pause() }
                    playing = false
                }
            }
            delay(100)
        }
    }

    // 离开这一页必须释放，否则预览会盖在别的歌上继续出声
    DisposableEffect(Unit) {
        onDispose { releasePlayer() }
    }

    /**
     * 拖动范围后同步试听：播放头落在范围外就暂停并回到新的起点；
     * 已经准备好的播放器也跟着换范围，避免继续播到用户已经排除的部分。
     */
    fun onRangeChanged(newStart: Long, newEnd: Long) {
        draftStartMs = newStart
        draftEndMs = newEnd
        if (loading) {
            // 范围都变了，旧请求不能再自动开播；让用户对新范围重新点试听
            releasePlayer()
        }
        if (headMs < newStart || headMs >= newEnd) {
            pausePreview()
            // pausePreview 会把播放头记成播放器当前位置；范围变了就明确回到新起点
            headMs = newStart
        }
        if (prepared) runCatching { player?.seekTo(headMs.toInt()) }
    }

    val startX = draftStartMs.toFloat() / duration * trackWidth
    val endX = draftEndMs.toFloat() / duration * trackWidth
    val headX = headMs.toFloat() / duration * trackWidth
    val handleWidth = with(density) { 12.dp.toPx() }
    val segments = remember(session.lines, session.selected, trackWidth, duration) {
        session.lines.filter { it.order in session.selected }.map { line ->
            val index = session.lines.indexOf(line)
            val next = session.lines.getOrNull(index + 1)?.timeMs ?: duration
            (line.timeMs.toFloat() / duration * trackWidth) to (next.toFloat() / duration * trackWidth)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                releasePlayer()
                onBack()
            }) {
                Icon(Icons.Filled.Close, "取消调整", tint = scheme.onSurface)
            }
            Text("调整片段", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                "${fmtMs(draftStartMs)} – ${fmtMs(draftEndMs)}",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = scheme.onSurface,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "· ${fmtMs((draftEndMs - draftStartMs).coerceAtLeast(0L))}",
                fontSize = 13.sp,
                color = scheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(22.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(84.dp)
                .onSizeChanged { trackWidth = it.width.toFloat().coerceAtLeast(1f) }
                .drawBehind {
                    if (trackWidth <= 1f) return@drawBehind
                    val trackHeight = 26.dp.toPx()
                    val top = (size.height - trackHeight) / 2
                    val radius = CornerRadius(9.dp.toPx())
                    drawRoundRect(scheme.surfaceContainerHighest, Offset(0f, top), Size(size.width, trackHeight), radius)
                    segments.forEach { (from, to) ->
                        drawRoundRect(
                            scheme.primary.copy(alpha = 0.55f),
                            Offset(from, top + 3.dp.toPx()),
                            Size((to - from).coerceAtLeast(2f), trackHeight - 6.dp.toPx()),
                            CornerRadius(6.dp.toPx()),
                        )
                    }
                    if (!available) return@drawBehind
                    drawRoundRect(
                        scheme.primary.copy(alpha = 0.14f),
                        Offset(startX, top - 8.dp.toPx()),
                        Size((endX - startX).coerceAtLeast(handleWidth), trackHeight + 16.dp.toPx()),
                        CornerRadius(12.dp.toPx()),
                    )
                    listOf(startX, endX).forEach { x ->
                        drawRoundRect(
                            scheme.primary,
                            Offset(x - handleWidth / 2, top - 10.dp.toPx()),
                            Size(handleWidth, trackHeight + 20.dp.toPx()),
                            CornerRadius(6.dp.toPx()),
                        )
                    }
                    // 播放头：试听位置，和两端手柄区分开（细线 + 顶部圆点）
                    drawLine(
                        scheme.tertiary,
                        Offset(headX, top - 14.dp.toPx()),
                        Offset(headX, top + trackHeight + 14.dp.toPx()),
                        strokeWidth = 3.dp.toPx(),
                    )
                    drawCircle(scheme.tertiary, radius = 5.dp.toPx(), center = Offset(headX, top - 14.dp.toPx()))
                }
                .pointerInput(available, trackWidth, duration) {
                    if (!available) return@pointerInput
                    var draggingStart = true
                    detectDragGestures(
                        onDragStart = { offset ->
                            val start = draftStartMs.toFloat() / duration * trackWidth
                            val end = draftEndMs.toFloat() / duration * trackWidth
                            draggingStart = abs(offset.x - start) <= abs(offset.x - end)
                        },
                        onDrag = { change, drag ->
                            change.consume()
                            val deltaMs = (drag.x / trackWidth * duration).toLong()
                            if (draggingStart) {
                                val next = (draftStartMs + deltaMs)
                                    .coerceIn(0L, (draftEndMs - MIN_CLIP_MS).coerceAtLeast(0L))
                                onRangeChanged(next, draftEndMs)
                            } else {
                                val next = (draftEndMs + deltaMs)
                                    .coerceIn((draftStartMs + MIN_CLIP_MS).coerceAtMost(duration), duration)
                                onRangeChanged(draftStartMs, next)
                            }
                        },
                    )
                },
        )
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("00:00", fontSize = 10.5.sp, color = scheme.onSurfaceVariant)
            Text(fmtMs(duration), fontSize = 10.5.sp, color = scheme.onSurfaceVariant)
        }

        if (!available) {
            Spacer(Modifier.height(14.dp))
            Text("这首歌词没有时间轴，只能整曲分享。", fontSize = 12.5.sp, color = scheme.error)
        } else if (draftEndMs <= draftStartMs) {
            // 选句时间不可信时不能给一个空滑杆（Slider 的 range 不能为空）
            Spacer(Modifier.height(14.dp))
            Text("这几句的时间轴不可用，换一句或改成整曲分享。", fontSize = 12.5.sp, color = scheme.error)
        } else {
            Spacer(Modifier.height(12.dp))
            Text(
                "拖两端手柄改范围；高亮段是选中的句子，区间内没选的歌词声音会保留。",
                fontSize = 11.5.sp,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("试听位置 ${fmtMs(headMs)}", fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                Slider(
                    value = headMs.toFloat().coerceIn(draftStartMs.toFloat(), draftEndMs.toFloat()),
                    onValueChange = { value ->
                        headMs = value.toLong().coerceIn(draftStartMs, draftEndMs)
                    },
                    onValueChangeFinished = {
                        if (prepared) runCatching { player?.seekTo(headMs.toInt()) }
                        pausePreview()
                    },
                    valueRange = draftStartMs.toFloat()..draftEndMs.toFloat(),
                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                )
            }
        }

        Spacer(Modifier.weight(1f))
        // 试听用独立的 MediaPlayer：主播放器可能正在放别的歌，不能被这条预览打断
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { togglePreview() },
                enabled = available && draftEndMs > draftStartMs && !loading,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Icon(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    null,
                    Modifier.width(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        loading -> "准备试听…"
                        playing -> "暂停"
                        prepared && headMs > draftStartMs -> "继续试听"
                        else -> "试听这一段"
                    },
                    maxLines = 1,
                )
            }
            IconButton(
                onClick = { stopPreview() },
                enabled = available && (prepared || loading),
                modifier = Modifier.height(48.dp).width(56.dp),
            ) {
                Icon(Icons.Filled.Stop, "停止试听", tint = scheme.onSurfaceVariant)
            }
        }
        if (previewError.isNotBlank()) {
            Text(previewError, fontSize = 11.5.sp, color = scheme.error, modifier = Modifier.padding(bottom = 6.dp))
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = {
                releasePlayer()
                onBack()
            }, modifier = Modifier.weight(1f)) { Text("取消") }
            Button(
                onClick = {
                    // 只有确认才写回会话：取消/返回保留会话原来的范围
                    session.clipStartMs = draftStartMs
                    session.clipEndMs = draftEndMs
                    session.clipSelection = session.selected
                    session.onlineMode = ShareMode.Clip
                    releasePlayer()
                    onConfirm()
                },
                enabled = available && draftEndMs > draftStartMs,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Text("确认范围")
            }
        }
    }
}

/** 片段的起止时间：分:秒（超过一小时也够用，分享不会那么长）。 */
private fun fmtMs(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

/** 片段最短 1 秒：再短就没有分享的意义，也会被服务端判无效。 */
private const val MIN_CLIP_MS = 1_000L
