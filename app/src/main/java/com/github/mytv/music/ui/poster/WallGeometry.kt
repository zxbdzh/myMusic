/*
 * 海报墙几何。版式机制改编自 chthollyphile/folia-major 的 Lattice（AGPL-3.0）：
 * https://github.com/chthollyphile/folia-major
 *
 * 12×8 格的块，块内 12 个海报位；4 个手画模板 × 4 种镜像，模板按块坐标线性步进、镜像按块坐标哈希，
 * 队列第 i 首占第 i 个位；一格放大到 6×6 时只重排它所在的块（重排表见 WallReflowTable）。
 * 纯 Kotlin，不依赖 Compose / Android，方便单测。
 */
package com.github.mytv.music.ui.poster

import com.github.mytv.music.data.ZoomScope
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 块内一个海报位，单位是格：x 在 0..12、y 在 0..8 之内。 */
internal data class UnitRect(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h

    /** 短边格数，决定圆角档位。 */
    val shortSide: Int get() = min(w, h)
}

/** 墙面坐标（dp）里的矩形，宽高已经扣掉缝。 */
internal data class WallRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h
    val centerX: Float get() = x + w / 2
    val centerY: Float get() = y + h / 2
}

/** 墙面坐标里的一点。镜头位置就是屏幕左上角落在墙面上的坐标。 */
internal data class WallPoint(val x: Float, val y: Float)

/** 第 (bx, by) 块里的第 slot 个位。块坐标可以为负。 */
internal data class SlotPos(val bx: Int, val by: Int, val slot: Int)

/** 镜头左上角能去的范围，两端都含。 */
internal data class WallBounds(val x0: Float, val x1: Float, val y0: Float, val y1: Float)

/** 需要画的块范围，两端都含。 */
internal data class BlockRange(val bx0: Int, val bx1: Int, val by0: Int, val by1: Int)

/** 墙上的一格：位置、坐的第几首（占位格也是 >= 0）、在序列里的次序、块内格子和墙面矩形。 */
internal data class WallTile(
    val pos: SlotPos,
    val song: Int,
    /** 序列里的次序，入场波按它排延迟（占位格也有）。 */
    val position: Int,
    val cells: UnitRect,
    val rect: WallRect,
    val grown: Boolean,
)

/**
 * 折痕切出的、放大卡要落进去的那一段（视口本地 dp）。[vertical] 为 true 时是 x 在 [start, end] 的一竖条
 * （书本 / 双竖的右页），false 时是 y 在 [start, end] 的一横条（桌面 / 双横的上半屏）；另一个方向占满视口。
 * 两端已经让过折痕两侧的安全距离（铰链按自己的宽度），见 FoldSplit。
 */
internal data class WallSegment(val vertical: Boolean, val start: Float, val end: Float) {
    val size: Float get() = end - start
}

/**
 * 墙面视口。[width] × [height] 是整块屏幕；[insetTop] / [insetBottom] 是浮层（顶栏、底部按钮）让出的高度，
 * 中间才是放大卡要落进去的可用区。原型取值：手机 360×800、上 84 下 92；平板 1280×800 不让（歌单模式底部 88）；
 * 电视 960×540、上 80（顶部一排控件）。
 * [segment] 是有分页的折痕时大卡那一段：大卡只在那一段里居中、不跨折痕，墙上别的格子照常铺满整屏。
 */
internal data class WallViewport(
    val width: Float,
    val height: Float,
    val insetTop: Float = 0f,
    val insetBottom: Float = 0f,
    val segment: WallSegment? = null,
) {
    val usableHeight: Float get() = height - insetTop - insetBottom

    /** 浮层让出后的可用区。 */
    val usableArea: WallRect get() = WallRect(0f, insetTop, width, usableHeight)

    /**
     * 大卡居中进去的区域：可用区和 [segment] 的交集。桌面姿态的上半屏扣掉顶栏后可能比大卡矮，
     * 这时由 [keepInSegment] 兜底：大卡可以压到浮层的边，但不能跨折痕。浮层把那一段整个盖住时只按那一段。
     */
    val cardArea: WallRect
        get() {
            val s = segment ?: return usableArea
            if (s.vertical) return WallRect(s.start, insetTop, s.size, usableHeight)
            val top = max(insetTop, s.start)
            val bottom = min(height - insetBottom, s.end)
            return if (bottom > top) WallRect(0f, top, width, bottom - top) else WallRect(0f, s.start, width, s.size)
        }

    /**
     * 大卡不许跨折痕：沿切分方向把镜头 [cam] 收到 [r] 整张落在 [segment] 里；那一段比大卡还窄时贴着它的起边。
     * 没有 [segment] 时原样返回。
     */
    fun keepInSegment(r: WallRect, cam: WallPoint): WallPoint {
        val s = segment ?: return cam
        return if (s.vertical) {
            WallPoint(clampLoose(cam.x, r.right - s.end, r.x - s.start), cam.y)
        } else {
            WallPoint(cam.x, clampLoose(cam.y, r.bottom - s.end, r.y - s.start))
        }
    }
}

/**
 * 每种设备的格距和圆角（dp），是视角倍数为 1 时的一档。格距 = 一格 + 一道缝，放大卡 6 格要放得进屏幕：
 * 手机 6×56−4 = 332，平板 6×102−6 = 606，电视 6×76−5 = 451（顶部让出 80 后正好放下）。
 * 矮平板（横屏、小平板）放不下 606 的大卡再加上下浮层，用电视的格距，但焦点安全区和平板一样。
 * 圆角三档：短边 2 格 / 短边 3 格以上 / 放大卡，取原型 TILE_STYLE；电视焦点时再加 [WallMetrics.FOCUS_RADIUS_BOOST]。
 * [feedRows] 是听歌模式带子的高度（块），[safeMargin] 是方向键焦点的安全区内缩，
 * [grownMin] 是拉远时大卡至少显示多大（拉远了歌词和按钮也还要能用，见 grownDisplaySize）。
 */
internal enum class WallKind(
    val pitch: Float,
    val gap: Float,
    val feedRows: Int,
    val radiusSmall: Float,
    val radiusLarge: Float,
    val radiusGrown: Float,
    val safeMargin: Float,
    val grownMin: Float,
) {
    Phone(pitch = 56f, gap = 4f, feedRows = 2, radiusSmall = 8f, radiusLarge = 10f, radiusGrown = 24f, safeMargin = 24f, grownMin = 240f),
    Tablet(pitch = 102f, gap = 6f, feedRows = 1, radiusSmall = 12f, radiusLarge = 16f, radiusGrown = 28f, safeMargin = 24f, grownMin = 240f),
    Tv(pitch = 76f, gap = 5f, feedRows = 1, radiusSmall = 10f, radiusLarge = 14f, radiusGrown = 24f, safeMargin = 40f, grownMin = 300f),
    ShortTablet(pitch = 76f, gap = 5f, feedRows = 1, radiusSmall = 10f, radiusLarge = 14f, radiusGrown = 24f, safeMargin = 24f, grownMin = 240f);

    /** 倍数为 1 时的大卡边长：332 / 606 / 451 / 451。 */
    val baseGrownSize: Float get() = WallLayout.GROW * pitch - gap

    /** 视角记在哪一份：矮平板和平板同一份。 */
    val scope: ZoomScope
        get() = when (this) {
            Phone -> ZoomScope.Phone
            Tablet, ShortTablet -> ZoomScope.Tablet
            Tv -> ZoomScope.Tv
        }
}

/**
 * 墙这一次的格距：设备档 [kind] 乘视角倍数 [zoom]（海报墙设置里的「视角」，0.5 远 … 1.25 近）。
 * 格距、缝、小格圆角跟着倍数缩放，世界坐标对倍数是线性的（换倍数时镜头可以精确换算，见 zoomCamera）；
 * 大卡圆角、带子高度和焦点安全区（屏幕上的距离）不缩放。大卡的槽位永远是 6×6 格，显示多大另算（grownDisplaySize）。
 */
internal data class WallMetrics(val kind: WallKind, val zoom: Float = 1f) {
    val pitch: Float get() = kind.pitch * zoom
    val gap: Float get() = kind.gap * zoom
    val radiusSmall: Float get() = max(MIN_RADIUS, kind.radiusSmall * zoom)
    val radiusLarge: Float get() = max(MIN_RADIUS, kind.radiusLarge * zoom)
    val radiusGrown: Float get() = kind.radiusGrown
    val feedRows: Int get() = kind.feedRows
    val safeMargin: Float get() = kind.safeMargin

    val blockWidth: Float get() = WallLayout.BLOCK_W * pitch
    val blockHeight: Float get() = WallLayout.BLOCK_H * pitch

    /** 放大卡的槽位边长（6×6 格）。 */
    val grownSize: Float get() = WallLayout.GROW * pitch - gap

    /** 格子太小（格距不到 40dp：手机、电视拉到 0.5×）时整面墙收起序号和格子上的字，只剩封面。 */
    val compact: Boolean get() = pitch < COMPACT_PITCH

    fun cornerRadius(cells: UnitRect, grown: Boolean): Float = when {
        grown -> radiusGrown
        cells.shortSide >= 3 -> radiusLarge
        else -> radiusSmall
    }

    companion object {
        val Phone = WallMetrics(WallKind.Phone)
        val Tablet = WallMetrics(WallKind.Tablet)
        val Tv = WallMetrics(WallKind.Tv)
        val ShortTablet = WallMetrics(WallKind.ShortTablet)

        /** 四档、倍数 1。 */
        val entries: List<WallMetrics> = WallKind.entries.map { WallMetrics(it) }

        const val FOCUS_RADIUS_BOOST = 8f

        /** 稿子的「格子 < 40dp」：按格距算，整面墙统一收起，不会有的格子有字有的没字。 */
        const val COMPACT_PITCH = 40f

        /** 拉远后小格圆角的下限（稿子 max(4, 8·zoom)）。 */
        const val MIN_RADIUS = 4f
    }
}

/** 块的几何：模板、镜像、阅读顺序、放大重排、块内格到墙面 dp 的换算。 */
internal object WallLayout {
    const val BLOCK_W = 12
    const val BLOCK_H = 8
    const val SLOTS = 12
    const val GROW = 6

    /** 允许的格子尺寸（宽 × 高）；模板和重排都只用这些。 */
    val SIZES: List<Pair<Int, Int>> = listOf(
        2 to 2, 3 to 2, 2 to 3, 2 to 4, 4 to 2, 3 to 4, 4 to 3, 4 to 4, 6 to 2, 6 to 3, 6 to 4,
    )

    /** 四个手画模板，每个正好铺满 12×8、12 块。 */
    val TEMPLATES: List<List<UnitRect>> = listOf(
        rects(0, 0, 4, 4, 4, 0, 2, 2, 6, 0, 3, 2, 9, 0, 3, 4, 4, 2, 2, 3, 6, 2, 3, 2, 0, 4, 4, 2, 0, 6, 2, 2, 2, 6, 2, 2, 4, 5, 2, 3, 6, 4, 4, 4, 10, 4, 2, 4),
        rects(0, 0, 6, 3, 6, 0, 2, 2, 8, 0, 4, 3, 6, 2, 2, 2, 0, 3, 2, 3, 2, 3, 4, 3, 0, 6, 2, 2, 2, 6, 4, 2, 6, 4, 2, 4, 8, 3, 4, 2, 8, 5, 2, 3, 10, 5, 2, 3),
        rects(0, 0, 3, 2, 3, 0, 3, 2, 6, 0, 6, 4, 0, 2, 2, 4, 2, 2, 4, 4, 0, 6, 2, 2, 2, 6, 2, 2, 4, 6, 2, 2, 6, 4, 3, 2, 6, 6, 3, 2, 9, 4, 3, 2, 9, 6, 3, 2),
        rects(0, 0, 2, 4, 2, 0, 4, 3, 6, 0, 2, 2, 8, 0, 4, 2, 6, 2, 6, 4, 2, 3, 2, 2, 4, 3, 2, 2, 0, 4, 2, 4, 2, 5, 4, 3, 6, 6, 2, 2, 8, 6, 2, 2, 10, 6, 2, 2),
    )

    private fun rects(vararg v: Int): List<UnitRect> = v.toList().chunked(4) { UnitRect(it[0], it[1], it[2], it[3]) }

    private val READING = compareBy<UnitRect>({ it.y }, { it.x })

    /** 模板 × 镜像的 16 种块，已按阅读顺序（先行后列）排好：第 k 个位就是第 k 个矩形。 */
    private val BASE: List<List<UnitRect>> = List(16) { k -> mirrored(TEMPLATES[k / 4], k % 4).sortedWith(READING) }

    /** 镜像：第 1 位左右翻，第 2 位上下翻。 */
    fun mirrored(rects: List<UnitRect>, mirror: Int): List<UnitRect> = rects.map { r ->
        UnitRect(
            if ((mirror and 1) != 0) BLOCK_W - r.x - r.w else r.x,
            if ((mirror and 2) != 0) BLOCK_H - r.y - r.h else r.y,
            r.w,
            r.h,
        )
    }

    /** 模板按块坐标线性步进，相邻块总是不同模板。 */
    fun templateOf(bx: Int, by: Int): Int = (bx + by * 2).mod(4)

    /** 块坐标哈希，与原型的 32 位无符号结果逐位一致。 */
    fun blockHash(bx: Int, by: Int): Long {
        var h = bx * 374761393 + by * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return (h xor (h ushr 16)).toLong() and 0xFFFFFFFFL
    }

    fun mirrorOf(bx: Int, by: Int): Int = (blockHash(bx, by) % 4).toInt()

    /** 未放大时块内 12 个位，按阅读顺序。 */
    fun slotRects(template: Int, mirror: Int): List<UnitRect> = BASE[template * 4 + mirror]

    /** 第 [grownSlot] 位放大到 6×6 后整块的 12 个位，其余各位仍对应原来那首。 */
    fun reflowedRects(template: Int, mirror: Int, grownSlot: Int): List<UnitRect> =
        WallReflowTable.rects(template, mirror, grownSlot)

    /** 某块此刻的 12 个位：放大格在这块里就用重排结果，其他块不动。 */
    fun blockRects(bx: Int, by: Int, grown: SlotPos?): List<UnitRect> {
        val t = templateOf(bx, by)
        val m = mirrorOf(bx, by)
        return if (grown != null && grown.bx == bx && grown.by == by) reflowedRects(t, m, grown.slot) else slotRects(t, m)
    }

    /** 块内格子换成墙面 dp：左上角按格距对齐，宽高扣一道缝。 */
    fun world(bx: Int, by: Int, r: UnitRect, metrics: WallMetrics): WallRect {
        val p = metrics.pitch
        val g = metrics.gap
        return WallRect((bx * BLOCK_W + r.x) * p, (by * BLOCK_H + r.y) * p, r.w * p - g, r.h * p - g)
    }
}

/** 听歌模式队尾接的占位格数。 */
internal const val FEED_GHOSTS = 18

/**
 * 占位格（墙上还没有歌的位）的合成下标起点。真实歌曲用的是队列下标，不会撞上这个数；
 * 用它而不是“≥ 已出歌数”，是因为去重会把显示序列压缩，真实下标可能比已出歌数还大。
 */
internal const val GHOST_BASE = 1 shl 24

internal fun ghostSlot(position: Int): Int = GHOST_BASE + position

internal fun isGhostSlot(value: Int): Boolean = value >= GHOST_BASE

/**
 * 块在“同心环展开”里的序号：从原点块起，第 r 环绕原点一圈共 8r 块，环内按先行后列（by, bx）排。
 * 第 r 环从 (2r−1)² 号块开始——环 0 只有原点块，环 1 是它周围 8 块，以此类推。
 * 这样队列从头铺开时会从原点向上下左右一起长，而不是只往一个方向。
 * 纯函数，[Expanding] 的 songAt 每格都要算它，所以只做几次乘加。
 */
internal fun ringIndexOf(bx: Int, by: Int): Int {
    val r = max(abs(bx), abs(by))
    if (r == 0) return 0
    val base = (2 * r - 1) * (2 * r - 1)
    val off = when {
        by == -r -> bx + r
        by == r -> 6 * r - 1 + (bx + r)
        else -> 2 * r + 1 + 2 * (by + r - 1) + if (bx == -r) 0 else 1
    }
    return base + off
}

/** 第 [index] 号块所在的环（切比雪夫半径，原点块是 0）。 */
internal fun ringOfBlockIndex(index: Int): Int {
    val (bx, by) = blockAtRing(index)
    return max(abs(bx), abs(by))
}

/** 空间槽位序号（[WallField.Expanding.spatialOf]）所在的环；环序单调，槽位越大环只增不减。 */
internal fun ringOfSpatial(s: Int): Int = ringOfBlockIndex(s.floorDiv(WallLayout.SLOTS))

/** [ringIndexOf] 的反函数：第 [index] 号块在哪儿。块数最多几百，线性找环比开方稳。 */
internal fun blockAtRing(index: Int): Pair<Int, Int> {
    var r = 0
    while ((2 * (r + 1) - 1) * (2 * (r + 1) - 1) <= index) r++
    if (r == 0) return 0 to 0
    val off = index - (2 * r - 1) * (2 * r - 1)
    val width = 2 * r + 1
    val middle = 4 * r - 2
    return when {
        off < width -> (off - r) to -r
        off < width + middle -> {
            val k = off - width
            (if (k % 2 == 0) -r else r) to (-r + 1 + k / 2)
        }
        else -> (off - width - middle - r) to r
    }
}

/** 一位坐的是第几首。 */
internal sealed interface WallField {
    /** 序列里已出多少首（不含占位格）。 */
    val songs: Int

    /** 这一位在序列里的次序；-1 表示这里不画。入场波按它排延迟。 */
    fun positionAt(bx: Int, by: Int, slot: Int): Int

    /** 坐在这一位上的歌：真实队列下标，占位格是 [GHOST_BASE] 起的合成值，-1 表示这里不画。 */
    fun songAt(bx: Int, by: Int, slot: Int): Int

    /** 是不是占位场最外一圈的占位格；循环墙没有边，默认 false。 */
    fun isEdgeGhost(v: Int): Boolean = false

    /**
     * 普通墙：cols × rows 块组成一个重复单元，向四周无限平铺，单元里多出来的位从第 1 首接着循环。
     * 块坐标为负也按周期取模。[n] 为 0 时整面墙为空。
     * [order] 是显示序列（第 k 位坐队列里的第几首），开着“隐藏重复录音”时比 n 短。
     */
    data class Looping(val n: Int, val cols: Int, val rows: Int, val order: List<Int>? = null) : WallField {
        override val songs: Int get() = n

        /** 单元里第 [index] 位坐队列里的第几首。 */
        fun songOf(index: Int): Int = order?.let { it[index.mod(it.size)] } ?: (index % n)

        override fun positionAt(bx: Int, by: Int, slot: Int): Int =
            if (n <= 0) -1 else ((by.mod(rows) * cols + bx.mod(cols)) * WallLayout.SLOTS + slot) % n

        override fun songAt(bx: Int, by: Int, slot: Int): Int {
            val p = positionAt(bx, by, slot)
            return if (p < 0) -1 else songOf(p)
        }
    }

    /**
     * 听歌模式 / 聚合漫游的墙：推荐流不循环，号一直往后发。块按同心环从原点块铺开（见 [ringIndexOf]）。
     *
     * 占位场是**有限的**：只在已落位的歌占到的环（[occupiedRing]）之外再铺 [ghostRings] 环，更外围的块直接不画，
     * 所以远处不会是一片无限延伸的暗块，镜头也拖不出这道边。
     *
     * [placed] 是“空间槽位 → 显示序列第几首”的落位表（由 [PosterWallState] 按视野维护）：新歌追加到真实队尾后
     * 先填眼前的空槽，已有卡片的位置不动。没有表时退化成“第 i 首坐第 i 个槽位”（环序展开）。
     * [order] 同 [Looping.order]。
     */
    data class Expanding(
        override val songs: Int,
        val order: List<Int>? = null,
        /** 已出歌覆盖到的块之外再铺几环占位；0 表示不铺，墙到已出歌那一环为止。 */
        val ghostRings: Int = GHOST_RINGS,
        /** 空间槽位（[spatialOf]）→ 显示序列第几首；-1 是还没落位的占位格。null 表示按环序顺序铺。 */
        val placed: IntArray? = null,
    ) : WallField {
        /** 这一位在环序里的槽位号（块的环序号 × 一块的位数 + 块内位）。 */
        fun spatialOf(bx: Int, by: Int, slot: Int): Int = ringIndexOf(bx, by) * WallLayout.SLOTS + slot

        /** 已落位的歌占到的最外环；没有落位表时按已出歌数推算。 */
        val occupiedRing: Int by lazy(LazyThreadSafetyMode.NONE) { ringOfTable(placed) }

        /** 最后一首所在的环；0 首时就是原点块。 */
        val loadedRing: Int get() = occupiedRing

        /** 占位场最外一环：环号比它的块不画。 */
        val ghostRing: Int by lazy(LazyThreadSafetyMode.NONE) { occupiedRing + ghostRings }

        /** 占位场一共多少位（整环都算，环 0..[ghostRing] 是 (2r+1)² 块）。 */
        val fieldTiles: Int
            get() {
                val side = 2 * ghostRing + 1
                return side * side * WallLayout.SLOTS
            }

        /** 这一位坐的显示序列次序；空着的占位格返回它自己的槽位号（入场波也按它排延迟）。 */
        override fun positionAt(bx: Int, by: Int, slot: Int): Int {
            val s = spatialOf(bx, by, slot)
            val p = if (placed == null) s else placed.getOrNull(s) ?: -1
            return if (p >= 0) p else s
        }

        override fun songAt(bx: Int, by: Int, slot: Int): Int {
            // 占位场有边：最外一环之外不画，墙就到这里为止
            if (max(abs(bx), abs(by)) > ghostRing) return -1
            val s = spatialOf(bx, by, slot)
            val p = if (placed == null) s else placed.getOrNull(s) ?: -1
            return if (p in 0 until songs) (order?.getOrNull(p) ?: p) else ghostSlot(s)
        }

        /** 显示序列第 [i] 位坐在哪一格（[i] 是显示序列里的次序，不是队列下标）。 */
        fun posOfPosition(i: Int): SlotPos {
            val s = slotOf?.getOrNull(i) ?: i
            return posOfSpatial(if (s < 0) i else s)
        }

        /** 队列第 [song] 首在墙上的位置；不在这条流里返回 null。 */
        fun posOfSong(song: Int): SlotPos? {
            val i = if (order == null) {
                if (song !in 0 until songs) return null
                song
            } else {
                // 去重之后序列被压缩过，只能反查；被隐藏的那首（正在播放的除外）不在序列里
                order.indexOf(song).takeIf { it >= 0 } ?: return null
            }
            return posOfPosition(i)
        }

        fun isGhost(v: Int): Boolean = isGhostSlot(v)

        /** 占位场最外一环的占位格：续取时只让这一圈走微光，看起来像“正在往外铺”。 */
        override fun isEdgeGhost(v: Int): Boolean {
            if (!isGhostSlot(v)) return false
            return ringOfSpatial(v - GHOST_BASE) == ghostRing
        }

        /** 占位格越往外越淡：紧接已出歌那一环最深，到占位场最外沿淡到 0，边界不会留下一道硬边。 */
        fun ghostAlpha(v: Int): Float {
            val span = (ghostRing - occupiedRing).coerceAtLeast(1)
            val d = (ringOfSpatial(v - GHOST_BASE) - occupiedRing).coerceAtLeast(0)
            return GHOST_NEAR * (1f - d.toFloat() / span)
        }

        /** 去掉落位表的同一份场：判断“换没换场”时要比它，落位是墙自己维护的。 */
        fun withoutPlacement(): Expanding = if (placed == null) this else copy(placed = null)

        /** 显示序列第几首 → 空间槽位；没有落位表时恒等。按序列长度建一次，切歌跟随时反查用。 */
        private val slotOf: IntArray? by lazy(LazyThreadSafetyMode.NONE) {
            placed?.let { p ->
                IntArray(songs) { -1 }.also { out ->
                    for (s in p.indices) {
                        val v = p[s]
                        if (v in 0 until songs) out[v] = s
                    }
                }
            }
        }

        private fun posOfSpatial(s: Int): SlotPos {
            val (bx, by) = blockAtRing(s.floorDiv(WallLayout.SLOTS))
            return SlotPos(bx, by, s.mod(WallLayout.SLOTS))
        }

        /** 落位表里占到的最外环；没有表或表是空的时按已出歌数推算。 */
        private fun ringOfTable(t: IntArray?): Int {
            if (t != null) {
                for (s in t.indices.reversed()) if (t[s] >= 0) return ringOfSpatial(s)
            }
            return if (songs <= 0) 0 else ringOfBlockIndex((songs - 1).floorDiv(WallLayout.SLOTS))
        }
    }

    /**
     * 听歌模式：推荐流不循环。块按列排成一条 [rows] 块高的带子往右长，第 i 首坐第 i 个位，
     * 已出的 [songs] 首后面接 [ghosts] 个占位格。续上新歌只是让占位格翻成封面，已有格子一个都不动。
     * [order] 同 [Looping.order]。
     *
     * 墙已经不按这条带子排了（见 [Expanding]），留着是因为它仍是这批几何测试的对照实现。
     */
    data class FeedBand(val rows: Int, override val songs: Int, val ghosts: Int = FEED_GHOSTS, val order: List<Int>? = null) : WallField {
        /** 带子上要画的格数：歌 + 占位格。 */
        val tiles: Int get() = songs + ghosts

        override fun positionAt(bx: Int, by: Int, slot: Int): Int {
            if (bx < 0 || by < 0 || by >= rows) return -1
            val i = (bx * rows + by) * WallLayout.SLOTS + slot
            return if (i < tiles) i else -1
        }

        override fun songAt(bx: Int, by: Int, slot: Int): Int {
            val i = positionAt(bx, by, slot)
            if (i < 0) return -1
            if (i >= songs) return ghostSlot(i)
            return order?.getOrNull(i) ?: i
        }

        /**
         * 序列第 [i] 位的位置（[i] 是显示序列里的次序，不是队列下标）：按列优先，先填满一列的 [rows] 块再往右。
         */
        fun posOfPosition(i: Int): SlotPos {
            val k = i.floorDiv(WallLayout.SLOTS)
            return SlotPos(k.floorDiv(rows), k.mod(rows), i.mod(WallLayout.SLOTS))
        }

        /** 队列第 [song] 首在带子上的位置；不在这一条流里返回 null。 */
        fun posOfSong(song: Int): SlotPos? {
            val i = if (order == null) {
                if (song !in 0 until songs) return null
                song
            } else {
                // 去重之后序列被压缩过，只能反查；被隐藏的那首（正在播放的除外）不在序列里
                order.indexOf(song).takeIf { it >= 0 } ?: return null
            }
            return posOfPosition(i)
        }

        fun isGhost(i: Int): Boolean = isGhostSlot(i)

        /** 老带子没有分环，整条占位尾巴一起走微光（只留给对照测试）。 */
        override fun isEdgeGhost(v: Int): Boolean = isGhostSlot(v)

        /** 占位格越往后越淡：第一个 1，最后一个约 0.2。 */
        fun ghostAlpha(i: Int): Float = 1f - ((i - GHOST_BASE - songs).coerceAtLeast(0)).toFloat() / ghosts * 0.85f
    }
}

/** 听歌模式占位场在已出歌之外再铺几环。 */
internal const val GHOST_RINGS = 1

/** 新墙占位格的透明度：紧接队尾的那一格最明显，之后线性淡到 0（占位场的边）。 */
internal const val GHOST_NEAR = 0.55f

/** 普通墙的重复单元：ceil(N/12) 块，偏横向。 */
internal fun fieldFor(n: Int, order: List<Int>? = null): WallField.Looping {
    val count = order?.size ?: n
    val blocks = max(1, ceil(count / WallLayout.SLOTS.toDouble()).toInt())
    val cols = ceil(sqrt(blocks * 2.2 / 1.5)).toInt()
    return WallField.Looping(count, cols, ceil(blocks / cols.toDouble()).toInt(), order)
}

/** 听歌模式的带子，高度按设备取。 */
internal fun feedFor(metrics: WallMetrics, songs: Int, order: List<Int>? = null): WallField.FeedBand =
    WallField.FeedBand(metrics.feedRows, songs, order = order)

/** 听歌模式 / 聚合漫游的墙：从原点块向四周铺开，已出的歌之后再多铺 [ghostRings] 环占位（见 [WallField.Expanding]）。 */
internal fun expandingFor(
    songs: Int,
    order: List<Int>? = null,
    ghostRings: Int = GHOST_RINGS,
): WallField.Expanding = WallField.Expanding(songs, order, ghostRings)

/** 与原型的 clamp 相同：lo > hi 时取 hi（coerceIn 这时会抛异常）。 */
internal fun clampLoose(v: Float, lo: Float, hi: Float): Float = min(hi, max(lo, v))

/**
 * 墙面查询：哪一格坐哪首、格子在墙面上的位置、可见范围、找最近的一份、方向键焦点。
 * [grown] 是当前放大的格（只有它所在的块按重排表排）。不可变，放大格变了就换一个 [withGrown]。
 * [grownDisplay] 是大卡实际显示的边长（见 grownDisplaySize）：槽位永远 6×6，显示时以槽位中心放大 / 缩小；
 * 比槽位大时，中心落进大卡显示矩形的普通格被盖住，不画、不进方向键。
 */
internal class WallScene(
    val metrics: WallMetrics,
    val field: WallField,
    val grown: SlotPos? = null,
    val grownDisplay: Float = metrics.grownSize,
) {
    fun withGrown(p: SlotPos?): WallScene = WallScene(metrics, field, p, grownDisplay)

    fun withField(f: WallField): WallScene = WallScene(metrics, f, grown, grownDisplay)

    fun withGrownDisplay(size: Float): WallScene = if (size == grownDisplay) this else WallScene(metrics, field, grown, size)

    /** 大卡此刻的显示矩形；没有大卡为 null。 */
    val grownRect: WallRect? by lazy(LazyThreadSafetyMode.NONE) {
        grown?.let { g -> slotWorld(g).resizedAround(grownDisplay) }
    }

    /** 普通格被大卡盖住：大卡显示得比槽位大，格子中心落在大卡里。 */
    fun coveredByGrown(p: SlotPos, w: WallRect): Boolean {
        if (p == grown || grownDisplay <= metrics.grownSize) return false
        val g = grownRect ?: return false
        return w.centerX > g.x && w.centerX < g.right && w.centerY > g.y && w.centerY < g.bottom
    }

    /** 格子在墙面上的位置：大卡换成显示矩形，其余就是槽位。 */
    private fun display(p: SlotPos, w: WallRect): WallRect = if (p == grown) w.resizedAround(grownDisplay) else w

    private fun slotWorld(p: SlotPos): WallRect = world(p.bx, p.by, rectsOf(p.bx, p.by)[p.slot])

    fun songAt(bx: Int, by: Int, slot: Int): Int = field.songAt(bx, by, slot)

    fun rectsOf(bx: Int, by: Int): List<UnitRect> = WallLayout.blockRects(bx, by, grown)

    fun world(bx: Int, by: Int, r: UnitRect): WallRect = WallLayout.world(bx, by, r, metrics)

    fun rectAt(p: SlotPos): WallRect = display(p, slotWorld(p))

    fun tileAt(p: SlotPos): WallTile {
        val cells = rectsOf(p.bx, p.by)[p.slot]
        return WallTile(p, songAt(p.bx, p.by, p.slot), field.positionAt(p.bx, p.by, p.slot), cells, display(p, world(p.bx, p.by, cells)), p == grown)
    }

    /** 镜头 [cam] 下要画的块：屏幕四周各多留两个格距。 */
    fun visibleBlocks(cam: WallPoint, viewport: WallViewport): BlockRange {
        val ov = metrics.pitch * 2
        val bw = metrics.blockWidth
        val bh = metrics.blockHeight
        return BlockRange(
            floor((cam.x - ov) / bw).toInt(),
            floor((cam.x + viewport.width + ov) / bw).toInt(),
            floor((cam.y - ov) / bh).toInt(),
            floor((cam.y + viewport.height + ov) / bh).toInt(),
        )
    }

    /** 要画的格子：可见块里不是 -1、且和“屏幕外扩两个格距”相交的格。顺序：块先行后列，块内按位。 */
    fun visibleTiles(cam: WallPoint, viewport: WallViewport): List<WallTile> {
        val ov = metrics.pitch * 2
        val range = visibleBlocks(cam, viewport)
        val out = ArrayList<WallTile>()
        for (by in range.by0..range.by1) for (bx in range.bx0..range.bx1) {
            val rs = rectsOf(bx, by)
            for (s in 0 until WallLayout.SLOTS) {
                val song = songAt(bx, by, s)
                if (song < 0) continue
                val p = SlotPos(bx, by, s)
                val w = display(p, world(bx, by, rs[s]))
                if (w.right < cam.x - ov || w.x > cam.x + viewport.width + ov ||
                    w.bottom < cam.y - ov || w.y > cam.y + viewport.height + ov
                ) continue
                if (coveredByGrown(p, w)) continue
                out += WallTile(p, song, field.positionAt(bx, by, s), rs[s], w, p == grown)
            }
        }
        return out
    }

    /** [p] 所在块和周围 8 块里所有要画的格（方向键只在这里找）；被大卡盖住的不算。 */
    fun tilesNear(p: SlotPos): List<WallTile> {
        val out = ArrayList<WallTile>()
        for (by in p.by - 1..p.by + 1) for (bx in p.bx - 1..p.bx + 1) {
            val rs = rectsOf(bx, by)
            for (s in 0 until WallLayout.SLOTS) {
                val song = songAt(bx, by, s)
                if (song < 0) continue
                val pos = SlotPos(bx, by, s)
                val w = display(pos, world(bx, by, rs[s]))
                if (coveredByGrown(pos, w)) continue
                out += WallTile(pos, song, field.positionAt(bx, by, s), rs[s], w, pos == grown)
            }
        }
        return out
    }

    /**
     * 这首歌离屏幕点 [screen]（相对镜头 [cam]）最近的一份。普通墙按重复单元精确找：一首歌每隔 [WallField.Looping.cols]
     * 块 / [WallField.Looping.rows] 块出现一次，块里的版式随块坐标换模板，所以对单元里每个坐这首歌的位取离查询点最近的那个重复。
     * 不能只在中心块周围几块里找——墙拖远以后那几块里可能一份都没有，切歌跟随、“定位”就会找不到。
     * 听歌模式每首只有一份，直接算位置；占位格、越界和没有这首歌时返回 null。
     */
    fun nearestCopy(song: Int, cam: WallPoint, screen: WallPoint): SlotPos? {
        val f = field
        if (f is WallField.Expanding) return if (song >= 0) f.posOfSong(song) else null
        if (f is WallField.FeedBand) return if (song >= 0) f.posOfSong(song) else null
        val looping = f as? WallField.Looping ?: return null
        val n = looping.n
        if (n <= 0 || song < 0) return null
        val wx = cam.x + screen.x
        val wy = cam.y + screen.y
        val cols = looping.cols
        val rows = looping.rows
        val unitW = cols * metrics.blockWidth
        val unitH = rows * metrics.blockHeight
        val unitSlots = cols * rows * WallLayout.SLOTS
        var best: SlotPos? = null
        var bd = Float.POSITIVE_INFINITY
        // 重复单元里坐这首歌的位：单元第 index 位坐的是序列第 index % n 首，序列再映射成队列下标
        for (index in 0 until unitSlots) {
            if (looping.songOf(index) != song) continue
            val block = index / WallLayout.SLOTS
            val slot = index % WallLayout.SLOTS
            val c = block % cols
            val r = block / cols
            // 这个位每隔一个重复单元出现一次。块内位置（模板、镜像随块坐标变）最多偏出一格，所以取查询点所在的那个
            // 重复和前后各一个，最近的一份一定在这三个里
            val m0 = floor((wx - c * metrics.blockWidth) / unitW).toInt()
            val k0 = floor((wy - r * metrics.blockHeight) / unitH).toInt()
            for (dk in -1..1) for (dm in -1..1) {
                val bx = c + (m0 + dm) * cols
                val by = r + (k0 + dk) * rows
                val w = world(bx, by, rectsOf(bx, by)[slot])
                val d = hypot(w.centerX - wx, w.centerY - wy)
                if (d < bd) {
                    bd = d
                    best = SlotPos(bx, by, slot)
                }
            }
        }
        return best
    }

    /** 方向键第一下：选离可用区中心最近的一格（有折痕时是大卡那一段的中心，一般就是大卡）。 */
    fun initialFocus(cam: WallPoint, viewport: WallViewport): SlotPos? {
        val a = viewport.cardArea
        val cx = cam.x + a.x + a.w / 2
        val cy = cam.y + a.y + a.h / 2
        val center = SlotPos(floor(cx / metrics.blockWidth).toInt(), floor(cy / metrics.blockHeight).toInt(), 0)
        var best: SlotPos? = null
        var bd = Float.POSITIVE_INFINITY
        for (c in tilesNear(center)) {
            val d = hypot(c.rect.centerX - cx, c.rect.centerY - cy)
            if (d < bd) {
                bd = d
                best = c.pos
            }
        }
        return best
    }

    /**
     * 方向键：从 [focus] 往 (dx, dy) 找下一格。候选必须整格在前方，得分见 [focusScore]；
     * 得分相差不到 0.5 时选横向偏移小的，再平就保留先找到的。没有候选返回 null（焦点不动）。
     */
    fun focusNeighbour(focus: SlotPos, dx: Int, dy: Int): SlotPos? {
        require((dx == 0) != (dy == 0)) { "方向只能是上下左右之一" }
        val cur = rectAt(focus)
        var best: SlotPos? = null
        var bs = Float.POSITIVE_INFINITY
        var bside = Float.POSITIVE_INFINITY
        for (c in tilesNear(focus)) {
            if (c.pos == focus) continue
            val sc = focusScore(cur, c.rect, dx, dy, metrics.pitch) ?: continue
            if (sc.score < bs - 0.5f || (abs(sc.score - bs) <= 0.5f && sc.side < bside)) {
                bs = sc.score
                bside = sc.side
                best = c.pos
            }
        }
        return best
    }

    /**
     * 听歌模式：铺满整屏、不露空边时镜头能去的范围。
     * - 老带子：左边到第一块，右边到最后一个占位格所在的块；带子比屏幕矮时上下居中，比屏幕窄时贴左。
     * - 四向占位场：环 0..[WallField.Expanding.ghostRing] 围成的方块，视野四边都夹在这块里面，
     *   拖到边就是墙的尽头，不会拖进没有格子的空白。
     * 普通墙无边，返回 null。
     */
    fun fillRange(viewport: WallViewport): WallBounds? = when (val f = field) {
        is WallField.FeedBand -> {
            val h = f.rows * metrics.blockHeight
            val right = (f.posOfPosition(f.tiles - 1).bx + 1) * metrics.blockWidth
            val y0: Float
            val y1: Float
            if (h >= viewport.height) {
                y0 = 0f
                y1 = h - viewport.height
            } else {
                y0 = (h - viewport.height) / 2
                y1 = y0
            }
            WallBounds(0f, max(0f, right - viewport.width), y0, y1)
        }
        is WallField.Expanding -> {
            val r = f.ghostRing
            val x0 = -r * metrics.blockWidth
            val x1 = (r + 1) * metrics.blockWidth
            val y0 = -r * metrics.blockHeight
            val y1 = (r + 1) * metrics.blockHeight
            // 场比屏幕还小时照样不能倒转：lo > hi 时上下限都收成同一侧
            WallBounds(x0, max(x0, x1 - viewport.width), y0, max(y0, y1 - viewport.height))
        }
        else -> null
    }

    /** 拖动、甩动和漂移的边界：铺满范围再四周放宽一个格距；四向占位场不放宽，边就是墙边。 */
    fun bounds(viewport: WallViewport): WallBounds? {
        val f = fillRange(viewport) ?: return null
        if (field is WallField.Expanding) return f
        val m = metrics.pitch
        return WallBounds(f.x0 - m, f.x1 + m, f.y0 - m, f.y1 + m)
    }
}

/** 方向键候选的得分：[score] 越小越优先，[side] 是横向（垂直于方向）的中心偏移，平分时比它。 */
internal data class FocusScore(val score: Float, val side: Float)

/**
 * 从 [cur] 往 (dx, dy) 看 [cand]：不整格在前方（允许 1dp 误差）返回 null。
 * 得分 = 沿方向的间距 + 横向错开时的惩罚（错开距离 × 2 + 一个格距）。
 */
internal fun focusScore(cur: WallRect, cand: WallRect, dx: Int, dy: Int, pitch: Float): FocusScore? {
    val eps = 1f
    val gap: Float
    val miss: Float
    val side: Float
    if (dx != 0) {
        if (if (dx > 0) cand.x < cur.right - eps else cand.right > cur.x + eps) return null
        gap = if (dx > 0) cand.x - cur.right else cur.x - cand.right
        miss = max(0f, max(cand.y, cur.y) - min(cand.bottom, cur.bottom))
        side = abs(cand.centerY - cur.centerY)
    } else {
        if (if (dy > 0) cand.y < cur.bottom - eps else cand.bottom > cur.y + eps) return null
        gap = if (dy > 0) cand.y - cur.bottom else cur.y - cand.bottom
        miss = max(0f, max(cand.x, cur.x) - min(cand.right, cur.right))
        side = abs(cand.centerX - cur.centerX)
    }
    return FocusScore(gap + if (miss > 0f) 2 * miss + pitch else 0f, side)
}
