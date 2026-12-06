package com.github.mytv.music.data.share

import com.github.mytv.music.data.DOWNLOAD_DONE
import com.github.mytv.music.data.DownloadRecord
import java.io.File

/**
 * 分享前能不能直接拿已经下载好的整曲，省掉一次整曲下载。
 *
 * 条件（缺一即不复用）：
 * - 记录属于这首歌，状态是「已完成」；
 * - 文件还在、不是空文件；
 * - 本地文件的码率不高于分享档：分享固定用标准档省流量，拿 320k / 无损去上传只会更慢，
 *   也不该在用户不知情时把上传体积放大。
 *
 * 码率未知（0）按「可能更大」处理，不复用——宁可下载一份标准档，也不赌。
 * 返回可上传的文件；不复用时返回 null，交给取流准备。返回的是用户自己的下载文件，
 * 调用方**不能删它**。
 */
internal fun reusableShareAudio(
    songKey: String,
    record: DownloadRecord?,
    downloadBitrateKbps: Int,
    shareBitrateKbps: Int,
    fileExists: (String) -> Boolean = { path -> File(path).let { it.isFile && it.length() > 0 } },
): File? {
    if (record == null) return null
    if (record.key != songKey || record.state != DOWNLOAD_DONE) return null
    if (downloadBitrateKbps !in 1..shareBitrateKbps) return null
    if (!fileExists(record.path)) return null
    return File(record.path)
}

/** 分享档的码率上限：标准档 128k，允许平台常见的 96–160k 编码。 */
internal const val SHARE_AUDIO_MAX_KBPS = 160
