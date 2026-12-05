package com.mytv.mymusic.data.share

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.net.URI

/*
 * 微信网页分享卡片（WXWebpageObject）的纯逻辑：字段长度、链接校验、缩略图压缩。
 * 发送动作在 WeChatShareSender 里，这里不碰 SDK，方便单元测试。
 *
 * 卡片内容由客户端直接给微信（title / description / thumbData），不依赖落地页的
 * og:title 等标签；点开卡片仍然是这个网页链接。
 */

/** 微信官方上限：title ≤512 字节、description ≤1KB、thumbData ≤32KB。 */
internal const val WECHAT_TITLE_MAX_BYTES = 512
internal const val WECHAT_DESC_MAX_BYTES = 1024
internal const val WECHAT_THUMB_MAX_BYTES = 32 * 1024

/**
 * 微信入口是否出现：电视上不提供；没有构建期 AppID 或设备没装微信时整个隐藏，
 * 不给用户一个点了才知道不可用的按钮。
 */
internal fun weChatEntryVisible(isTv: Boolean, configured: Boolean, installed: Boolean): Boolean =
    !isTv && configured && installed

/**
 * 卡片链接：微信是在接收方设备上打开这个地址，所以只接受公网可访问的 http/https。
 * - [onlineOnly] 为 true（二维码目标选了在线听歌）时只用在线链接，不偷偷换成原曲；
 * - 否则优先原曲链接，没有可用的再用在线链接。
 */
internal fun weChatCardLink(songLink: String, onlineUrl: String?, onlineOnly: Boolean): String? =
    if (onlineOnly) {
        weChatUrlOrNull(onlineUrl.orEmpty())
    } else {
        weChatUrlOrNull(songLink) ?: weChatUrlOrNull(onlineUrl.orEmpty())
    }

/** 可分享的网页地址：http/https、有 host、不带账号信息、不是本机回环。不是就返回 null。 */
internal fun weChatUrlOrNull(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val uri = runCatching { URI(text) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
    // 带账号的地址会把用户名/password泄露到微信聊天里，直接拒绝
    if (uri.userInfo != null) return null
    if (shareHostIsLoopback(host)) return null
    return text
}

/**
 * 卡片标题「歌名 - 歌手」，按 UTF-8 字节截到微信上限（不是字符数，中文一个字 3 字节）。
 * 超长时留一个省略号；标题为空时用歌手或固定名称兜底。
 */
internal fun weChatCardTitle(title: String, artist: String): String {
    val parts = listOf(title.trim(), artist.trim()).filter { it.isNotEmpty() }
    val base = parts.joinToString(" - ").ifEmpty { "myMusic 分享" }
    return truncateUtf8(base, WECHAT_TITLE_MAX_BYTES)
}

/** 卡片描述：微信在会话列表里显示成第二行；同样按字节截断。 */
internal fun weChatCardDescription(artist: String, source: String = "myMusic"): String {
    val base = listOf(artist.trim(), "来自 $source").filter { it.isNotEmpty() }.joinToString(" · ")
    return truncateUtf8(base, WECHAT_DESC_MAX_BYTES)
}

/**
 * 按 UTF-8 字节数截断，保证不切坏多字节字符。
 * 超限时用「…」占位，总长度仍然不超过 [maxBytes]。
 */
internal fun truncateUtf8(text: String, maxBytes: Int): String {
    if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
    val ellipsis = "…"
    val budget = (maxBytes - ellipsis.toByteArray(Charsets.UTF_8).size).coerceAtLeast(0)
    val out = StringBuilder()
    var bytes = 0
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        val piece = String(Character.toChars(codePoint))
        val size = piece.toByteArray(Charsets.UTF_8).size
        if (bytes + size > budget) break
        out.append(piece)
        bytes += size
        index += Character.charCount(codePoint)
    }
    return out.append(ellipsis).toString()
}

/**
 * 把封面压成微信缩略图：先居中裁成正方形，再逐步缩尺寸、降 JPEG 质量，直到 ≤32KB。
 * 做不到就返回 null——微信允许不带缩略图，发一个超限的 thumbData 反而会被拒收。
 *
 * 不回收 [source]（调用方还要用它画界面），只回收中间产生的位图。
 */
internal fun weChatThumbnail(source: Bitmap): ByteArray? {
    if (source.width <= 0 || source.height <= 0) return null
    val square = squareCrop(source)
    try {
        var side = 256
        while (side >= 64) {
            val scaled = if (square.width == side) square else Bitmap.createScaledBitmap(square, side, side, true)
            try {
                for (quality in intArrayOf(85, 70, 55, 40, 30, 20)) {
                    val bytes = jpegBytes(scaled, quality)
                    if (bytes != null && bytes.size <= WECHAT_THUMB_MAX_BYTES) return bytes
                }
            } finally {
                if (scaled !== square) scaled.recycle()
            }
            side /= 2
        }
        return null
    } finally {
        if (square !== source) square.recycle()
    }
}

/** 居中裁成正方形；原图已经是正方形时直接返回原图（不新建、不回收）。 */
private fun squareCrop(source: Bitmap): Bitmap {
    val side = minOf(source.width, source.height)
    if (side == source.width && side == source.height) return source
    val left = (source.width - side) / 2
    val top = (source.height - side) / 2
    return Bitmap.createBitmap(source, left, top, side, side)
}

private fun jpegBytes(bitmap: Bitmap, quality: Int): ByteArray? = runCatching {
    ByteArrayOutputStream().use { output ->
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) null else output.toByteArray()
    }
}.getOrNull()

/**
 * 没有封面时的默认缩略图：直接画 Launcher 图标。
 * Adaptive Icon 的 XML 不能用 BitmapFactory 解码，这里统一走 Drawable。
 */
internal fun appIconThumbnail(context: android.content.Context): ByteArray? = runCatching {
    val drawable = context.applicationInfo.loadIcon(context.packageManager) ?: return null
    val size = 256
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    drawable.setBounds(0, 0, size, size)
    drawable.draw(canvas)
    weChatThumbnail(bitmap).also { bitmap.recycle() }
}.getOrNull()
