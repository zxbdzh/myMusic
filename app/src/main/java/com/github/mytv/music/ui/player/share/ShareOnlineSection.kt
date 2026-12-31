package com.github.mytv.music.ui.player.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.github.mytv.music.ui.components.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.github.mytv.music.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.music.data.share.ShareDefaultView
import com.github.mytv.music.data.share.ShareMode
import com.github.mytv.music.data.share.SharePublishPhase
import com.github.mytv.music.data.share.SharePublishState
import com.github.mytv.music.ui.components.ConnectedToggleGroup
import com.github.mytv.music.ui.formatBytes

/**
 * 分享页的「在线听歌」区块：模式（整曲 / 片段）、打开方式、分享音质与真实字节、发布状态与听歌链接。
 *
 * 没配置分享服务时整块不出现（[configured] 为 false），不在分享页催用户去配置。
 * 上传进度只显示真实字节：准备阶段是「已下载 x / y」，上传阶段是「x% · a/b」，服务端接管后不再给百分比。
 */
@Composable
internal fun ShareOnlineSection(
    publish: SharePublishState,
    configured: Boolean,
    clipAvailable: Boolean,
    durationLabel: String,
    /** 这次要上传的整曲大小；片段模式下也是整曲，服务端负责裁剪。 */
    sizeLabel: String,
    qualityLabel: String,
    mode: ShareMode,
    defaultView: ShareDefaultView,
    qrUsesListen: Boolean,
    onMode: (ShareMode) -> Unit,
    onDefaultView: (ShareDefaultView) -> Unit,
    onAdjustClip: () -> Unit,
    onPublish: () -> Unit,
    onStop: () -> Unit,
    // 复制前由调用方先向服务端确认这条链接还有效，组件本身只负责发出口令
    onCopyLink: () -> Unit,
) {
    if (!configured) return
    val scheme = MaterialTheme.colorScheme
    val busy = publish.busy
    Surface(shape = RoundedCornerShape(18.dp), color = scheme.surfaceContainerLow) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("在线听歌", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text(publish.phase.label, fontSize = 12.sp, color = scheme.onSurfaceVariant)
            }

            ConnectedToggleGroup(
                // 片段模式需要可靠时间戳：不可用时只留整曲，并把原因写在下面；
                // 传输中不允许改内容，否则任务结果会和界面对不上
                options = if (clipAvailable) listOf(ShareMode.Full, ShareMode.Clip) else listOf(ShareMode.Full),
                // 时间轴不可用时即使会话里残留 Clip 也不能显示成已选片段
                selected = if (clipAvailable) mode else ShareMode.Full,
                onSelect = { next -> if (!busy) onMode(next) },
                label = { if (it == ShareMode.Full) "整曲" else "片段" },
                compact = true,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("打开时", fontSize = 12.sp, color = scheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                ConnectedToggleGroup(
                    options = ShareDefaultView.entries,
                    selected = defaultView,
                    onSelect = { next -> if (!busy) onDefaultView(next) },
                    label = { it.label },
                    compact = true,
                )
            }

            when (publish.phase) {
                SharePublishPhase.Checking -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("正在检查这份内容有没有发布过…", fontSize = 12.sp, color = scheme.onSurfaceVariant)
                }

                SharePublishPhase.Preparing -> {
                    if (publish.totalBytes > 0) {
                        LinearProgressIndicator(progress = { publish.progress }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Text(
                        "正在准备音频… ${bytePair(publish.preparedBytes, publish.totalBytes)}",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                    )
                }

                SharePublishPhase.Uploading -> {
                    LinearProgressIndicator(
                        progress = { publish.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "上传中 ${(publish.progress * 100).toInt()}% · ${bytePair(publish.uploadedBytes, publish.totalBytes)}",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                    )
                }

                SharePublishPhase.Processing -> {
                    // 服务端接管后就没有客户端进度了：给转圈，不给假百分比
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("服务端处理中… 完成后链接会出现在这里", fontSize = 12.sp, color = scheme.onSurfaceVariant)
                }

                SharePublishPhase.Ready -> {
                    Text(publish.url, fontSize = 12.sp, color = scheme.primary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onCopyLink) { Text("复制链接") }
                        if (mode == ShareMode.Clip) {
                            TextButton(onClick = onAdjustClip) { Text("调整片段") }
                        }
                    }
                    Text(durationLabel, fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                }

                SharePublishPhase.Failed -> {
                    Text(publish.error.ifBlank { "发布失败" }, fontSize = 12.sp, color = scheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onPublish) { Text("重试") }
                        if (mode == ShareMode.Clip) {
                            TextButton(onClick = onAdjustClip) { Text("调整片段") }
                        }
                    }
                    Text("$durationLabel · $sizeLabel · $qualityLabel", fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                }

                else -> {
                    Text("$durationLabel · $sizeLabel", fontSize = 12.sp, color = scheme.onSurfaceVariant)
                    Text(qualityLabel, fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                    Text(
                        "准备后会先查有没有发布过，再上传一份整曲音频；服务端负责裁剪片段。",
                        fontSize = 11.5.sp,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }

            if (publish.phase == SharePublishPhase.Processing) {
                Text(
                    "服务器会继续处理，可以退出这一页；不自动撤销，需要时去「我的分享」里撤销。",
                    fontSize = 11.5.sp,
                    color = scheme.onSurfaceVariant,
                )
            } else if (busy) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("还可以停下：停止会取消这次传输。", fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                    TextButton(onClick = onStop) { Text("停止") }
                }
            }
            if (!clipAvailable) {
                Text("这首歌词没有时间轴，只能整曲分享。", fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
            }
            if (publish.actualQuality.isNotBlank()) {
                // 平台给不了标准档时照实说实际拿到的是什么，不冒充用户以为的档位
                Text("实际音质：${publish.actualQuality}", fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
            }
            if (qrUsesListen) {
                Text(
                    if (publish.phase == SharePublishPhase.Ready) {
                        "卡片二维码使用在线听歌链接。"
                    } else {
                        "卡片二维码要等听歌链接就绪；保存图片也会先等它。"
                    },
                    fontSize = 11.5.sp,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 「已传 / 总共」：总长未知时只显示已传，不编一个分母。 */
private fun bytePair(done: Long, total: Long): String = when {
    total > 0 -> "${formatBytes(done)} / ${formatBytes(total)}"
    done > 0 -> formatBytes(done)
    else -> ""
}
