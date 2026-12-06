package com.github.mytv.music.data.share

import android.content.Context
import android.graphics.Bitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.github.mytv.music.AppLog
import com.github.mytv.music.data.Song
import com.github.mytv.music.ui.poster.coverUrlAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * 上传给听歌页的封面。
 *
 * 卡片上的封面是异步加载的 Compose 位图，发布协程拿不到；这里用同一套 Coil 取图，
 * 压成 JPEG 落到缓存文件，再随请求上传。服务端要求封面 ≤10MB，压完超限就不带，
 * 让听歌页用默认背景——不能为了封面把整次分享卡死。
 */
internal data class ShareCoverFile(
    val file: File,
    val mimeType: String,
    val hash: String,
)

/** 取封面并编码；没有封面、取图失败或超出服务端上限时返回 null。 */
internal suspend fun prepareShareCover(context: Context, song: Song): ShareCoverFile? {
    if (song.cover.isBlank()) return null
    val bytes = runCatching { loadAndEncodeCover(context, coverUrlAt(song.cover, COVER_PX)) }
        .onFailure { AppLog.w(TAG, "封面编码失败：${it.message}") }
        .getOrNull()
        ?: return null
    if (bytes.size > MAX_COVER_BYTES) {
        AppLog.w(TAG, "封面超过服务端上限：${bytes.size} 字节")
        return null
    }
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    val directory = File(context.cacheDir, "share").apply { mkdirs() }
    // 只清一天前的旧封面：可能还有另一个分享任务正在上传它自己的封面，不能按当前哈希把别的删掉
    val stale = System.currentTimeMillis() - COVER_KEEP_MS
    directory.listFiles()?.filter { it.name.startsWith("cover-") && it.lastModified() < stale }?.forEach { it.delete() }
    return withContext(Dispatchers.IO) {
        runCatching {
            // 每次用唯一临时文件：同一首歌可能同时有两个任务（分享页准备 + 服务端复用检查），
            // 固定文件名会让一方删掉另一方正在读的封面
            val temp = File.createTempFile("cover-$hash-", ".jpg", directory).apply { writeBytes(bytes) }
            ShareCoverFile(temp, "image/jpeg", hash)
        }.onFailure { AppLog.w(TAG, "封面落盘失败：${it.message}") }.getOrNull()
    }
}

private suspend fun loadAndEncodeCover(context: Context, url: String): ByteArray {
    val request = ImageRequest.Builder(context)
        .data(url)
        .size(COVER_PX)
        // API 26–27 对硬件位图做压缩会直接崩；分享封面不需要 GPU 位图
        .allowHardware(false)
        .build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
        ?: error("封面没有加载成功")
    val bitmap = result.image.toBitmap()
    return ByteArrayOutputStream().use { output ->
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, COVER_QUALITY, output)) { "封面压缩失败" }
        output.toByteArray()
    }
}

private const val TAG = "ShareCover"
private const val COVER_PX = 1200
private const val COVER_QUALITY = 90
private const val MAX_COVER_BYTES = 10 * 1024 * 1024
private const val COVER_KEEP_MS = 24 * 3600_000L
