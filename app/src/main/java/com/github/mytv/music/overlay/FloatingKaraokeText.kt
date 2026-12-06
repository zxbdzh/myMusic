package com.github.mytv.music.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.os.Build
import android.widget.TextView
import com.github.mytv.music.ui.player.KaraokeUnsungAlpha

/** 沿用 TextView 的真实换行、字体回退和省略号，亮层只沿已唱过的字形范围绘制。 */
internal class FloatingKaraokeText(context: Context) : TextView(context) {
    private var words = emptyList<FloatingLyricWord>()
    private var position = 0L
    private val selection = Path()
    private val highlight = Path()
    private val bounds = RectF()
    private val sweep = Path()

    fun highlightAt(words: List<FloatingLyricWord>, position: Long) {
        if (this.words == words && (words.isEmpty() || this.position == position)) return
        this.words = words
        this.position = position
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val layout = layout
        if (words.isEmpty() || layout == null || words.all { position >= it.endMs }) {
            super.onDraw(canvas)
            return
        }
        // 不改 TextView 样式和文本，暂停与每帧填色都不触发重新排版。
        highlight.rewind()
        for (word in words) {
            val progressed = (word.end - word.start) * lyricWordProgress(word.startMs, word.endMs, position)
            if (progressed <= 0f) continue
            val firstLine = layout.getLineForOffset(word.start)
            val lastLine = layout.getLineForOffset(word.end - 1)
            for (line in firstLine..lastLine) {
                val start = maxOf(word.start, layout.getLineStart(line))
                val ellipsis = layout.getEllipsisCount(line)
                val visibleEnd = if (ellipsis > 0) layout.getLineStart(line) + layout.getEllipsisStart(line)
                    else layout.getLineEnd(line)
                val end = minOf(word.end, visibleEnd)
                if (start >= end) continue
                val fraction = ((progressed - (start - word.start)) / (end - start)).coerceIn(0f, 1f)
                if (fraction == 0f) continue
                selection.rewind()
                layout.getSelectionPath(start, end, selection)
                if (fraction < 1f) {
                    selection.computeBounds(bounds, true)
                    val width = bounds.width() * fraction
                    sweep.rewind()
                    if (layout.isRtlCharAt(start)) {
                        sweep.addRect(bounds.right - width, bounds.top, bounds.right, bounds.bottom, Path.Direction.CW)
                    } else {
                        sweep.addRect(bounds.left, bounds.top, bounds.left + width, bounds.bottom, Path.Direction.CW)
                    }
                    selection.op(sweep, Path.Op.INTERSECT)
                }
                highlight.addPath(selection)
            }
        }
        highlight.offset(compoundPaddingLeft.toFloat(), extendedPaddingTop.toFloat())
        val dimClip = canvas.save()
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 26) canvas.clipOutPath(highlight) else canvas.clipPath(highlight, Region.Op.DIFFERENCE)
        val dim = canvas.saveLayerAlpha(null, (KaraokeUnsungAlpha * 255).toInt())
        super.onDraw(canvas)
        canvas.restoreToCount(dim)
        canvas.restoreToCount(dimClip)
        val save = canvas.save()
        canvas.clipPath(highlight)
        super.onDraw(canvas)
        canvas.restoreToCount(save)
    }
}
