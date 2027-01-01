package com.github.mytv.music.ui.artist

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.withTranslation
import com.github.mytv.music.ui.CollectionUiState
import com.github.mytv.music.ui.settings.QrEncoder

internal fun CollectionUiState.albumShareArtist(): String = album?.artist.orEmpty().ifBlank {
    songs.firstOrNull { it.displayArtist.isNotBlank() }?.displayArtist.orEmpty()
}.ifBlank {
    subtitle.replace(Regex("(?:^| / )[0-9]+ 首$"), "").trim().takeUnless { it == "专辑" }.orEmpty()
}.ifBlank { "未知歌手" }

// 按实际换行高度分页。用位置标记每一首，不能按歌曲 id 合并重复收录的曲目。
internal fun albumPageRanges(heights: List<Int>, available: Int): List<IntRange> = buildList {
    var start = 0
    var used = 0
    heights.forEachIndexed { i, height ->
        if (i > start && used + height > available) {
            add(start until i)
            start = i
            used = 0
        }
        used += height
    }
    if (start < heights.size) add(start until heights.size)
}

private const val WIDTH = 960
private const val MARGIN = 56
private const val ART = 324
private val ink = 0xFF182731.toInt()
private val accent = 0xFF136765.toInt()
private val paper = 0xFFF9F8F2.toInt()

private fun lettering(size: Int, tone: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = tone
    textSize = size.toFloat()
    typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
}

private fun lines(text: String, paint: TextPaint, width: Int, maxLines: Int): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
        .setIncludePad(false)
        .setMaxLines(maxLines)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()

/** 预览和存图用同一份排版，单页限制在约 12 MB，不为整张长专辑分配巨幅位图。 */
internal class AlbumShareCard(collection: CollectionUiState, private val cover: Bitmap?) {
    private val album = collection.album
    private val title = album?.name.orEmpty().ifBlank { collection.title }.ifBlank { "未命名专辑" }
    private val heading = lines(title, lettering(52, ink, true), 484, 10)
    private val byline = lines(collection.albumShareArtist(), lettering(35, accent), 484, 6)
    private val headerHeight = maxOf(ART, heading.height + byline.height + 80)
    private val trackPaint = lettering(38, ink)
    private val tracks = collection.songs.map { lines(it.title, trackPaint, 736, 18) }
    private val link = albumShareLink(album?.link.orEmpty())
    private val qr = link?.let(QrEncoder::encode)
    val linkTooLong = link != null && qr == null
    private val qrSide = qr?.let { maxOf(200, (it.size + 8) * 2) } ?: 0
    private val fixed = MARGIN + headerHeight + 140 + if (qr == null) MARGIN else qrSide + 88
    private val heights = tracks.map { it.height + 32 }
    val pages = albumPageRanges(heights, 3160 - fixed)

    fun height(page: Int) = fixed + pages[page].sumOf { heights[it] }

    // StaticLayout 会复用画笔，预览预取和保存不能同时绘制。
    @Synchronized
    fun render(page: Int, width: Int = WIDTH): Bitmap {
        val scale = width.toFloat() / WIDTH
        val bitmap = Bitmap.createBitmap(width, (height(page) * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        canvas.drawColor(paper)
        val label = lettering(28, accent, true)
        val rule = Paint().apply { color = Color.rgb(206, 215, 210) }
        val top = MARGIN + (headerHeight - ART) / 2
        if (cover != null) {
            val x = (cover.width - cover.height).coerceAtLeast(0) / 2
            val y = (cover.height - cover.width).coerceAtLeast(0) / 2
            canvas.drawBitmap(cover, Rect(x, y, cover.width - x, cover.height - y),
                Rect(MARGIN, top, MARGIN + ART, top + ART), Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
            val cy = top + ART / 2f
            canvas.drawCircle(218f, cy, 162f, disc)
            disc.color = accent
            canvas.drawCircle(218f, cy, 68f, disc)
            disc.color = paper
            canvas.drawCircle(218f, cy, 12f, disc)
        }
        canvas.withTranslation(420f, MARGIN + (headerHeight - heading.height - byline.height - 80) / 2f) {
            drawText("A L B U M", 0f, 26f, label)
            translate(0f, 56f)
            heading.draw(this)
            translate(0f, heading.height + 24f)
            byline.draw(this)
        }
        var y = MARGIN + headerHeight + 42f
        canvas.drawRect(56f, y, 904f, y + 3, label)
        canvas.drawText("曲目清单   /   ${tracks.size} 首", 56f, y + 59, label)
        if (pages.size > 1) {
            label.textAlign = Paint.Align.RIGHT
            canvas.drawText("${page + 1} / ${pages.size}", 904f, y + 59, label)
            label.textAlign = Paint.Align.LEFT
        }
        y += 98
        for (i in pages[page]) {
            canvas.drawRect(56f, y, 904f, y + 2, rule)
            canvas.drawText((i + 1).toString().padStart(2, '0'), 56f, y + 16 + tracks[i].getLineBaseline(0), label)
            canvas.withTranslation(168f, y + 16f) { tracks[i].draw(this) }
            y += heights[i]
        }
        qr?.let { matrix ->
            canvas.drawRect(56f, y, 904f, y + 2, rule)
            canvas.drawText("扫码查看原专辑", 56f, y + 42 + qrSide / 2f, label)
            val left = 904f - qrSide
            val paint = Paint().apply { color = Color.WHITE }
            canvas.drawRect(left, y + 32, 904f, y + 32 + qrSide, paint)
            paint.color = Color.BLACK
            // 整像素码点，四边至少留四个空白模块。
            val cell = qrSide / (matrix.size + 8)
            val pad = (qrSide - cell * matrix.size) / 2
            for (row in matrix.indices) for (col in matrix.indices) {
                if (!matrix[row][col]) continue
                val x = left + pad + col * cell
                val py = y + 32 + pad + row * cell
                canvas.drawRect(x, py, x + cell, py + cell, paint)
            }
        }
        return bitmap
    }
}
