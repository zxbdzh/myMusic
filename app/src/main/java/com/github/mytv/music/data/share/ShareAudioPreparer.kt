package com.github.mytv.music.data.share

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import com.github.mytv.music.AppLog
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** 音频准备失败的类别：地址被拒要重新取流，其余直接提示。 */
internal enum class SharePrepareFailure {
    /** 401/403/404/410：这条地址已经失效（签名过期、换账号、下架）。 */
    Rejected,

    /** 200 但一个字节都没有。 */
    Empty,

    /** 其它 HTTP 错误或写盘失败。 */
    Io,
}

internal class SharePrepareException(
    val failure: SharePrepareFailure,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * 把取流地址落成分享用的临时文件。
 *
 * 只负责"这一条地址能不能拿到完整音频"：地址失效（[SharePrepareFailure.Rejected]）由调用方
 * 重新取流后重试一次，其余错误直接提示。失败一定删掉半截文件，避免把空文件传上去。
 *
 * [onCall] 每次请求前拿到 OkHttp 的 Call：用户点「停止」时要能立刻 cancel，别等 CDN 把这块读完。
 */
internal class ShareAudioPreparer(
    private val directory: File,
    private val http: OkHttpClient,
    private val onCall: ((okhttp3.Call) -> Unit)? = null,
) {
    suspend fun prepare(
        url: String,
        extension: String,
        headers: Map<String, String> = emptyMap(),
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): File = runInterruptible(Dispatchers.IO) {
        directory.mkdirs()
        val target = File.createTempFile("share-", ".${extension.ifBlank { "bin" }}", directory)
        // 失败时要能报出读到多少，所以放在 try 外面
        var written = 0L
        var total = -1L
        try {
            // 防盗链的源（例如 B 站 CDN）必须和正常下载带同一套请求头，否则直接 403
            val request = Request.Builder().url(url).apply {
                headers.forEach { (name, value) -> header(name, value) }
            }.build()
            val call = http.newCall(request)
            onCall?.invoke(call)
            val response = try {
                call.execute()
            } catch (error: IOException) {
                throw SharePrepareException(SharePrepareFailure.Io, "下载音频失败：${error.message}", error)
            }
            response.use { body ->
                if (body.code in REJECTED_CODES) {
                    throw SharePrepareException(SharePrepareFailure.Rejected, "音频地址已失效：HTTP ${body.code}")
                }
                if (!body.isSuccessful) {
                    throw SharePrepareException(SharePrepareFailure.Io, "下载音频失败：HTTP ${body.code}")
                }
                total = body.body.contentLength().takeIf { it > 0 } ?: -1L
                body.body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        // 读取中途断开（CDN 掐断、分块传输不完整）要归到 Io，别让它裸奔到上层
                        try {
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                written += count
                                // 没有 Content-Length 时总长报 -1，界面只显示已下载字节；
                                // 不能拿已读字节冒充总长，否则进度条会一直是满的
                                onProgress(written, total)
                            }
                        } catch (error: IOException) {
                            throw SharePrepareException(SharePrepareFailure.Io, "下载中断：${error.message}", error)
                        }
                    }
                }
            }
            if (written == 0L) throw SharePrepareException(SharePrepareFailure.Empty, "下载到的音频是空的")
            // 声明了总长就按总长核对：截断的文件整曲模式可能蒙混过关，片段模式重编码会直接失败
            if (total > 0 && written != total) {
                throw SharePrepareException(SharePrepareFailure.Io, "下载不完整：$written/$total 字节")
            }
            onProgress(written, written)
            target
        } catch (error: Exception) {
            target.delete()
            // 只记主机和已写字节，不把带签名的地址打进日志
            AppLog.w(
                "ShareAudioPreparer",
                "下载失败 host=${url.substringAfter("://").substringBefore("/").substringBefore("?")} " +
                    "written=$written total=$total 原因=${error.message}",
            )
            throw error
        }
    }

    private companion object {
        /** 地址本身失效：签名过期、被 CDN 拒、换账号、作品下架。 */
        val REJECTED_CODES = setOf(401, 403, 404, 410)
    }
}


