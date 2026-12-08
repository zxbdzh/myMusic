package com.github.mytv.music.data.share

/** 分享任务所处阶段。[label] 是界面用词，与「我的分享」的状态词一致。 */
enum class SharePublishPhase(val label: String) {
    /** 还没发布。 */
    Idle("未发布"),

    /** 正在问服务端有没有同一份内容；命中就直接拿回原链接。 */
    Checking("检查中"),

    /** 正在下载整曲音频，准备上传。 */
    Preparing("准备音频"),

    /** 正在上传音频副本。 */
    Uploading("上传中"),

    /** 服务端在处理（裁剪、转码）；这一阶段没有客户端进度，不能显示假百分比。 */
    Processing("服务端处理中"),

    /** 可收听，链接可用。 */
    Ready("可收听"),

    /** 失败，可重试。 */
    Failed("失败"),

    /** 已撤销。 */
    Revoked("已撤销"),

    /** 已过期。 */
    Expired("已过期"),
}

/**
 * 一次分享任务的 UI 状态。
 *
 * [snapshotKey] 是内容身份（[SharePublishDraft.contentKey]，含服务 origin）。发布状态按它分开保存：
 * 换歌、改选句或改片段后，旧任务的结果只属于旧快照，不能显示成当前内容的「可收听」；
 * 换一台分享服务也不会把上一台的链接显示出来。
 * [shareId] 用于领取链接前再向服务端确认一次，避免把已撤销/过期的地址交给系统分享。
 */
data class SharePublishState(
    val snapshotKey: String = "",
    val phase: SharePublishPhase = SharePublishPhase.Idle,
    val idempotencyKey: String = "",
    val shareId: String = "",
    /** 上传进度 0f..1f；准备阶段保持 0，界面用 [preparedBytes] 显示「正在下载」。 */
    val progress: Float = 0f,
    /** 已上传字节与这次上传的总字节（真实整曲文件大小，不是按片段比例估的）。 */
    val uploadedBytes: Long = 0,
    val totalBytes: Long = 0,
    /** 音频落盘后的真实字节数；准备完成前为 0。 */
    val preparedBytes: Long = 0,
    /** 实际取到的音质说明（例如「标准 · 128 kbps · MP3」）；平台降档时界面照实显示。 */
    val actualQuality: String = "",
    val url: String = "",
    val error: String = "",
    val attempts: Int = 0,
) {
    /** 能发起一次发布：还没有分享，或者已经失败/撤销/过期/被用户停止需要重来。 */
    val canPublish: Boolean
        get() = phase == SharePublishPhase.Idle || phase == SharePublishPhase.Failed ||
            phase == SharePublishPhase.Revoked || phase == SharePublishPhase.Expired

    /** 只有就绪的链接能撤销；发布中和已失效的状态不该给这个动作。 */
    val canRevoke: Boolean get() = phase == SharePublishPhase.Ready

    /** 任务还在本机/服务端手里，界面显示进度，不接受新的发布点击，但可以「停止」。 */
    val busy: Boolean
        get() = phase == SharePublishPhase.Checking || phase == SharePublishPhase.Preparing ||
            phase == SharePublishPhase.Uploading || phase == SharePublishPhase.Processing

    /** 传输在本机手里：还能真正停下；服务端接管后只能停止跟踪。 */
    val transferable: Boolean
        get() = phase == SharePublishPhase.Checking || phase == SharePublishPhase.Preparing ||
            phase == SharePublishPhase.Uploading

    /** 上传阶段且知道总长时才有百分比；准备阶段没有百分比可给。 */
    val hasUploadPercent: Boolean
        get() = phase == SharePublishPhase.Uploading && totalBytes > 0
}

internal sealed interface SharePublishEvent {
    /** 用户点「准备分享卡片」：先查复用，再准备音频。 */
    data class Start(val snapshotKey: String) : SharePublishEvent

    /** 服务端没有同一份内容，进入准备音频。 */
    data object ReuseMissed : SharePublishEvent

    /**
     * 准备音频时的下载进度。[totalBytes] 小于等于 0 表示服务端没给总长，只能显示已下载字节。
     * 这一阶段不是上传，界面不能把它说成「上传中 x%」。
     */
    data class DownloadProgress(val downloadedBytes: Long, val totalBytes: Long) : SharePublishEvent

    /** 音频已经准备好（[bytes] 是真实整曲文件大小），开始上传。 */
    data class AudioReady(val actualQuality: String = "", val bytes: Long = 0) : SharePublishEvent

    /** 上传进度：已写字节 / 总字节。 */
    data class Progress(val uploadedBytes: Long, val totalBytes: Long) : SharePublishEvent

    /** 音频已经交给服务端（202），后续进度只由服务端给。 */
    data class ServerAccepted(val shareId: String = "") : SharePublishEvent

    data class Ready(val shareId: String, val url: String) : SharePublishEvent

    /** [snapshotKey] 非空表示还没真正开始发布（例如查复用失败），也要把失败落在这次内容上。 */
    data class Failed(val reason: String, val snapshotKey: String = "") : SharePublishEvent

    /** 失败后重试：沿用同一个幂等键，避免超时后建出第二份分享。 */
    data object Retry : SharePublishEvent

    /**
     * 服务端处理失败后的自动重试：同一幂等键可以直接重传（服务端允许 failed 记录再上传），
     * 不换新键，避免留下两份分享。
     */
    data object Restart : SharePublishEvent

    /**
     * 用户主动停止：取消传输并回到「未发布」。
     *
     * 幂等键**保留**：服务端可能已经建了 awaiting_upload 记录，换新键会多留一份垃圾记录；
     * 下次重试沿用原键即可。
     */
    data object Cancel : SharePublishEvent

    data object Revoke : SharePublishEvent

    data object Expire : SharePublishEvent

    /** 进入分享页时服务端已有同一份内容的分享：直接可收听，不需要再传。 */
    data class Restored(val snapshotKey: String, val shareId: String, val url: String) : SharePublishEvent
}

/**
 * 分享任务的状态机。事件驱动、无副作用，发布器那一层只负责把真实进度和结果翻译成事件。
 *
 * 几条来自设计的硬规则：
 * - 发布中（检查/准备/上传/处理）不响应新的发布请求，连点不会建出第二份分享；
 * - 重试、停止后重来都沿用同一个幂等键；撤销/过期后才换新键（那是另一份分享）；
 * - 撤销/过期会清空链接——已经失效的地址不能再显示给用户复制；
 * - 同一内容已经可收听时再点发布是空操作，不重新上传。
 */
internal fun SharePublishState.reduce(
    event: SharePublishEvent,
    newKey: () -> String = ::newShareIdempotencyKey,
): SharePublishState = when (event) {
    is SharePublishEvent.Start -> when {
        // 已经在发布/已可收听：连点不重复建分享
        busy || phase == SharePublishPhase.Ready -> this
        else -> copy(
            phase = SharePublishPhase.Checking,
            snapshotKey = event.snapshotKey,
            // 同一份内容重试（失败后、停止后）沿用原键：服务端可能已经建过 awaiting_upload 记录。
            // 撤销/过期时键已被清空，那两种情况必须换新键。
            idempotencyKey = idempotencyKey.takeIf {
                it.isNotBlank() && snapshotKey == event.snapshotKey
            } ?: newKey(),
            shareId = "",
            progress = 0f,
            uploadedBytes = 0,
            totalBytes = 0,
            preparedBytes = 0,
            actualQuality = "",
            url = "",
            error = "",
            attempts = attempts + 1,
        )
    }

    SharePublishEvent.ReuseMissed ->
        if (phase == SharePublishPhase.Checking) copy(phase = SharePublishPhase.Preparing) else this

    is SharePublishEvent.DownloadProgress ->
        if (phase == SharePublishPhase.Preparing) {
            copy(
                preparedBytes = event.downloadedBytes.coerceAtLeast(0),
                totalBytes = event.totalBytes.coerceAtLeast(0),
                uploadedBytes = 0,
                progress = if (event.totalBytes > 0) {
                    (event.downloadedBytes.toFloat() / event.totalBytes).coerceIn(0f, 1f)
                } else {
                    0f
                },
            )
        } else {
            this
        }

    is SharePublishEvent.AudioReady ->
        if (phase == SharePublishPhase.Preparing) {
            copy(
                phase = SharePublishPhase.Uploading,
                preparedBytes = event.bytes,
                totalBytes = event.bytes,
                uploadedBytes = 0,
                progress = 0f,
                actualQuality = event.actualQuality,
            )
        } else {
            this
        }

    is SharePublishEvent.Progress ->
        // 只有上传阶段吃进度；总长为 0 时先记字节，等真实总长到了再算百分比
        if (phase == SharePublishPhase.Uploading) {
            val total = event.totalBytes.coerceAtLeast(0)
            copy(
                uploadedBytes = event.uploadedBytes.coerceAtLeast(0),
                totalBytes = if (total > 0) total else totalBytes,
                progress = if (total > 0) {
                    (event.uploadedBytes.toFloat() / total).coerceIn(0f, 1f)
                } else {
                    progress
                },
            )
        } else {
            this
        }

    is SharePublishEvent.ServerAccepted ->
        if (phase == SharePublishPhase.Uploading) {
            // 服务端接管后不再有客户端进度：字节停在整曲大小，界面显示「处理中」不给百分比
            copy(
                phase = SharePublishPhase.Processing,
                progress = 1f,
                uploadedBytes = totalBytes,
                shareId = event.shareId.ifBlank { shareId },
            )
        } else {
            this
        }

    is SharePublishEvent.Ready ->
        // 没有链接就不能算「可收听」：界面会把 Copy 按钮指向空串
        if (event.url.isNotBlank() && (
                phase == SharePublishPhase.Uploading || phase == SharePublishPhase.Processing ||
                    phase == SharePublishPhase.Checking || phase == SharePublishPhase.Preparing
                )
        ) {
            copy(
                phase = SharePublishPhase.Ready,
                progress = 1f,
                url = event.url,
                shareId = event.shareId.ifBlank { shareId },
                error = "",
            )
        } else {
            this
        }

    is SharePublishEvent.Failed -> when {
        // 查复用失败时还没进入发布：把失败落在这次内容上，用户点重试即可
        phase == SharePublishPhase.Idle && event.snapshotKey.isNotBlank() ->
            copy(snapshotKey = event.snapshotKey, phase = SharePublishPhase.Failed, error = event.reason)
        busy -> copy(phase = SharePublishPhase.Failed, progress = 0f, error = event.reason)
        else -> this
    }

    SharePublishEvent.Retry ->
        if (phase == SharePublishPhase.Failed) {
            copy(phase = SharePublishPhase.Checking, progress = 0f, uploadedBytes = 0, error = "", attempts = attempts + 1)
        } else {
            this
        }

    SharePublishEvent.Restart ->
        if (phase == SharePublishPhase.Processing || phase == SharePublishPhase.Failed) {
            copy(phase = SharePublishPhase.Preparing, progress = 0f, uploadedBytes = 0, error = "", attempts = attempts + 1)
        } else {
            this
        }

    SharePublishEvent.Cancel ->
        // 停止不是失败：清掉这次传输的进度和链接，保留内容身份与幂等键，用户想继续时再点准备
        if (busy) {
            copy(
                phase = SharePublishPhase.Idle,
                url = "",
                shareId = "",
                progress = 0f,
                uploadedBytes = 0,
                totalBytes = 0,
                preparedBytes = 0,
                actualQuality = "",
                error = "",
            )
        } else {
            this
        }

    SharePublishEvent.Revoke ->
        if (phase == SharePublishPhase.Ready) {
            // 撤销后重新发布是另一份分享，必须换新幂等键
            copy(phase = SharePublishPhase.Revoked, url = "", idempotencyKey = "")
        } else {
            this
        }

    SharePublishEvent.Expire ->
        if (phase == SharePublishPhase.Ready) {
            copy(phase = SharePublishPhase.Expired, url = "", idempotencyKey = "")
        } else {
            this
        }

    is SharePublishEvent.Restored ->
        if (event.url.isNotBlank() && !busy && phase != SharePublishPhase.Ready) {
            copy(
                phase = SharePublishPhase.Ready,
                snapshotKey = event.snapshotKey,
                shareId = event.shareId,
                progress = 1f,
                url = event.url,
                error = "",
            )
        } else {
            this
        }
}
