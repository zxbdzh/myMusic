package com.github.mytv.music.ui.poster

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 新墙（[WallField.Expanding]）：从原点块起按同心环向四周铺，四向都长，已出的歌之后全是占位格。
 */
class WallExpandTest {
    private val metrics = WallMetrics.Phone

    @Test
    fun ringIndexAndBlockReverseEachOther() {
        for (by in -4..4) for (bx in -4..4) {
            val index = ringIndexOf(bx, by)
            assertEquals("块 ($bx, $by)", bx to by, blockAtRing(index))
        }
    }

    @Test
    fun ringNumbersAreContiguousAndUnique() {
        // 环 0..4 一共 (2·4+1)² = 81 块，序号正好是 0..80
        val seen = HashSet<Int>()
        for (by in -4..4) for (bx in -4..4) assertTrue("块 ($bx, $by)", seen.add(ringIndexOf(bx, by)))
        assertEquals((0 until 81).toSet(), seen)
    }

    @Test
    fun theFirstBlockIsTheOriginAndEachRingWrapsIt() {
        assertEquals(0, ringIndexOf(0, 0))
        // 环 1 是原点周围那 8 块，序号 1..8：先上边一行，再两侧，最后下边一行
        assertEquals(1, ringIndexOf(-1, -1))
        assertEquals(2, ringIndexOf(0, -1))
        assertEquals(3, ringIndexOf(1, -1))
        assertEquals(4, ringIndexOf(-1, 0))
        assertEquals(5, ringIndexOf(1, 0))
        assertEquals(6, ringIndexOf(-1, 1))
        assertEquals(7, ringIndexOf(0, 1))
        assertEquals(8, ringIndexOf(1, 1))
        // 环 2 从 9 开始
        assertEquals(9, ringIndexOf(-2, -2))
    }

    @Test
    fun theQueueGrowsInAllFourDirections() {
        val f = WallField.Expanding(songs = 200)
        // 第 1 块（12 位）是原点；之后按环序落到上、左、右、下
        assertEquals(0, f.songAt(0, 0, 0))
        assertEquals(11, f.songAt(0, 0, 11))
        assertEquals(24, f.songAt(0, -1, 0))   // 上（块序号 2）
        assertEquals(48, f.songAt(-1, 0, 0))   // 左（块序号 4）
        assertEquals(60, f.songAt(1, 0, 0))    // 右（块序号 5）
        assertEquals(84, f.songAt(0, 1, 0))    // 下（块序号 7）
        // 四个方向都有格子，不是只往一个方向长
        val dirs = listOf(0 to -1, -1 to 0, 1 to 0, 0 to 1)
        assertTrue(dirs.all { (bx, by) -> f.songAt(bx, by, 0) in 0 until 200 })
    }

    @Test
    fun positionsPastTheQueueAreGhosts() {
        val f = WallField.Expanding(songs = 15)
        // (1, 0) 是块序号 5，第 3 位就是序列第 63 位：早就过了 15 首，是占位格
        val ghost = f.songAt(1, 0, 3)
        assertTrue(isGhostSlot(ghost))
        assertTrue(f.isGhost(ghost))
        assertEquals(63, ghost - GHOST_BASE)
        // 已经出来的歌不是占位格
        assertTrue(!f.isGhost(f.songAt(0, 0, 0)))
    }

    @Test
    fun ghostsFadeToNothingAtTheFieldEdge() {
        val f = WallField.Expanding(songs = 0)
        assertEquals(GHOST_NEAR, f.ghostAlpha(ghostSlot(0)), 1e-6f)
        // 按环计：已出歌那一环最深，往外一环淡一档
        assertTrue(f.ghostAlpha(ghostSlot(ringIndexOf(1, 0) * WallLayout.SLOTS)) < f.ghostAlpha(ghostSlot(0)))
        // 到占位场最外一格淡到接近 0：场有边，最外一圈不留硬边
        assertTrue(f.ghostAlpha(ghostSlot(f.fieldTiles - 1)) < 0.05f)
        // 再往外根本没有格子了
        assertEquals(-1, f.songAt(f.ghostRing + 1, 0, 0))
    }

    @Test
    fun aPlacementTableDecidesWhereEachSongSits() {
        // 落位表把第 0 首放到槽位 1、第 1 首放到槽位 0：位置不再等于序列次序
        val table = IntArray(25 * WallLayout.SLOTS) { -1 }
        table[1] = 0
        table[0] = 1
        val f = WallField.Expanding(songs = 2, placed = table)
        assertEquals(0, f.songAt(0, 0, 1))
        assertEquals(1, f.songAt(0, 0, 0))
        assertTrue(f.isGhost(f.songAt(0, 0, 2)))
        assertEquals(SlotPos(0, 0, 1), f.posOfSong(0))
        assertEquals(SlotPos(0, 0, 0), f.posOfSong(1))
        assertNull(f.posOfSong(2))
        // 场跟着落位表铺开，不会被“只有 2 首”缩回原点块
        assertTrue(f.ghostRing >= 1)
    }

    @Test
    fun appendingToAPlacementTableKeepsTheOldCardsWhereTheyAre() {
        val before = IntArray(25 * WallLayout.SLOTS) { -1 }
        for (i in 0 until 4) before[i * 3] = i
        val after = before.copyOf().also { it[13] = 4 }
        val a = WallField.Expanding(songs = 4, placed = before)
        val b = WallField.Expanding(songs = 5, placed = after)
        for (i in 0 until 4) assertEquals(a.posOfSong(i), b.posOfSong(i))
        val p = b.posOfSong(4)!!
        assertEquals(4, b.songAt(p.bx, p.by, p.slot))
        assertEquals(FieldChange.Append, fieldChange(a, b))
        // 落位表是墙自己维护的：只换表不算换场
        assertEquals(FieldChange.Same, fieldChange(a, WallField.Expanding(4, placed = after)))
    }

    @Test
    fun theGhostFieldIsFiniteAndRingShaped() {
        // 15 首占满环 0 和环 1，再往外只铺一环占位：环 3 起不画，远处不会是一片无限暗块
        val f = WallField.Expanding(songs = 15)
        assertEquals(1, f.loadedRing)
        assertEquals(2, f.ghostRing)
        assertEquals(25 * 12, f.fieldTiles)
        assertTrue(isGhostSlot(f.songAt(2, 0, 0)))      // 环 2：占位
        assertEquals(-1, f.songAt(3, 0, 0))              // 环 3：不画
        assertEquals(-1, f.songAt(0, -3, 5))
        // 镜头能去的范围就是这块方场，拖不出去
        val scene = WallScene(metrics, f)
        val vp = WallViewport(360f, 800f)
        val b = scene.bounds(vp)!!
        val r = f.ghostRing
        assertEquals(-r * metrics.blockWidth, b.x0, 1e-3f)
        assertEquals((r + 1) * metrics.blockWidth, b.x1 + vp.width, 1e-3f)
        assertEquals(-r * metrics.blockHeight, b.y0, 1e-3f)
        assertEquals((r + 1) * metrics.blockHeight, b.y1 + vp.height, 1e-3f)
    }

    @Test
    fun edgeGhostsAreOnlyTheOutermostRing() {
        val f = WallField.Expanding(songs = 15)
        val outer = f.songAt(2, 0, 0)   // 环 2，最外一环
        val inner = f.songAt(1, 0, 0)   // 环 1 第 0 位：序列第 60 位，早过了 15 首，是占位但不是最外环
        assertTrue(isGhostSlot(outer) && f.isEdgeGhost(outer))
        assertTrue(isGhostSlot(inner))
        assertFalse(f.isEdgeGhost(inner))
        assertFalse(f.isEdgeGhost(f.songAt(0, 0, 0)))
    }

    @Test
    fun aStalledFieldStopsAtTheLoadedRing() {
        // 流到头：不再往外铺占位，墙停在已出歌那一环
        val f = WallField.Expanding(songs = 15, ghostRings = 0)
        assertEquals(1, f.ghostRing)
        assertEquals(-1, f.songAt(2, 0, 0))
        assertTrue(isGhostSlot(f.songAt(1, 0, 11)))
    }

    @Test
    fun theViewportIsFullInsideTheFieldAndEmptyOutside() {
        // 队列只有 3 首，但在占位场里面拖到哪儿视野里都是格子；拖出场的边就是空背景
        val scene = WallScene(metrics, WallField.Expanding(songs = 3))
        val vp = WallViewport(360f, 800f)
        val b = scene.bounds(vp)!!
        for (cam in listOf(WallPoint(b.x0, b.y0), WallPoint(b.x1, b.y1), WallPoint((b.x0 + b.x1) / 2, (b.y0 + b.y1) / 2))) {
            val tiles = scene.visibleTiles(cam, vp)
            assertTrue("镜头 $cam", tiles.isNotEmpty())
            assertTrue("镜头 $cam", tiles.all { it.song >= 0 && it.position >= 0 })
            assertEquals(tiles.size, tiles.map { it.pos }.toSet().size)
        }
        val f = scene.field as WallField.Expanding
        val outside = (f.ghostRing + 1) * metrics.blockWidth
        assertTrue(scene.visibleTiles(WallPoint(outside, outside), vp).isEmpty())
    }

    @Test
    fun placeholdersSitRightAtTheEdgeSoTheyArePavedInAdvance() {
        // 原点块（12 位）铺满一屏时，屏幕边上紧接着就是占位格——不是等拖过去才铺
        val scene = WallScene(metrics, WallField.Expanding(songs = 12))
        val vp = WallViewport(360f, 800f)
        val cam = WallPoint(-12f, -4f)
        val tiles = scene.visibleTiles(cam, vp)
        val songs = tiles.filterNot { it.position >= 12 }
        val ghosts = tiles.filter { it.position >= 12 }
        assertTrue(songs.isNotEmpty())
        assertTrue(ghosts.isNotEmpty())
        // 占位格在屏幕里，而且紧挨着已有格子
        val maxSongRight = songs.maxOf { it.rect.right }
        assertTrue(ghosts.any { it.rect.x <= maxSongRight })
    }

    @Test
    fun focusStillWalksAPlacedField() {
        // 电视方向键不认落位表：焦点按格子找，挪到哪一格问 songAt 就知道坐的谁
        val table = IntArray(25 * WallLayout.SLOTS) { -1 }
        for (i in 0 until 12) table[i] = i
        val scene = WallScene(metrics, WallField.Expanding(songs = 12, placed = table))
        val vp = WallViewport(360f, 800f)
        val start = scene.initialFocus(WallPoint(-12f, -4f), vp)
        assertNotNull(start)
        val right = scene.focusNeighbour(start!!, 1, 0)
        assertNotNull(right)
        assertNotEquals(start, right)
        assertTrue(scene.songAt(right!!.bx, right.by, right.slot) >= 0)
    }

    @Test
    fun aNewBatchNeverMovesExistingTiles() {
        val before = WallField.Expanding(songs = 15)
        val after = WallField.Expanding(songs = 30)
        val a = WallScene(metrics, before)
        val b = WallScene(metrics, after)
        for (i in 0 until 15) {
            val p = before.posOfPosition(i)
            assertEquals(p, after.posOfPosition(i))
            assertEquals(a.rectAt(p), b.rectAt(p))
            assertEquals(i, before.songAt(p.bx, p.by, p.slot))
            assertEquals(i, after.songAt(p.bx, p.by, p.slot))
        }
        // 原来的占位格就地翻成封面，位置不动
        for (i in 15 until 30) {
            val p = before.posOfPosition(i)
            assertEquals(p, after.posOfPosition(i))
            assertTrue(before.isGhost(before.songAt(p.bx, p.by, p.slot)))
            assertEquals(i, after.songAt(p.bx, p.by, p.slot))
        }
    }

    @Test
    fun thePlayingSongIsFoundWhereverItLanded() {
        val f = WallField.Expanding(songs = 40)
        val scene = WallScene(metrics, f)
        for (i in 0 until 40) assertEquals(f.posOfPosition(i), scene.nearestCopy(i))
        assertNull(scene.nearestCopy(40))
        assertNull(scene.nearestCopy(-1))
    }

    @Test
    fun aPlainQueueStopsAtTheQueueEnd() {
        // 普通队列不循环、也不铺占位：墙就一面，队列铺完为止，同一首歌不会同时出现在两处
        val scene = WallScene(metrics, fieldFor(30))
        val tiles = scene.visibleTiles(WallPoint(0f, 0f), WallViewport(4000f, 4000f))
        assertTrue(tiles.isNotEmpty())
        assertTrue(tiles.all { it.song in 0 until 30 })
        assertEquals(tiles.size, tiles.map { it.song }.toSet().size)
        // 拖出墙外什么都没有
        assertTrue(scene.visibleTiles(WallPoint(-9000f, -9000f), WallViewport(360f, 800f)).isEmpty())
        assertTrue(scene.visibleTiles(WallPoint(9000f, 9000f), WallViewport(360f, 800f)).isEmpty())
    }

    @Test
    fun batchesOnlyWaveTheNewPositions() {
        // 续一批时只有新到的那几位参与入场波，已有的格子不重播
        val wave = WallWave.Batch(15, 30, WaveStyle.Full)
        val rect = WallRect(0f, 0f, 100f, 100f)
        assertEquals(WallEntrance.NOT_IN_WAVE, WallEntrance.delayOf(wave, 14, rect, 56f))
        assertEquals(0f, WallEntrance.delayOf(wave, 15, rect, 56f))
        assertNotEquals(WallEntrance.NOT_IN_WAVE, WallEntrance.delayOf(wave, 29, rect, 56f))
        assertEquals(WallEntrance.NOT_IN_WAVE, WallEntrance.delayOf(wave, 30, rect, 56f))
    }

    @Test
    fun expandingAppendOnlyWhenTheOrderIsUnchanged() {
        assertEquals(FieldChange.Append, fieldChange(WallField.Expanding(15), WallField.Expanding(30)))
        assertEquals(FieldChange.Same, fieldChange(WallField.Expanding(15), WallField.Expanding(15)))
        // 去重开关一变，显示序列换了：整面墙重排，不能当成“续一批”
        assertEquals(
            FieldChange.Reset,
            fieldChange(WallField.Expanding(15), WallField.Expanding(30, order = listOf(0, 2, 4))),
        )
        // 普通队列和听歌墙之间切换也是重排
        assertEquals(FieldChange.Reset, fieldChange(fieldFor(30), WallField.Expanding(30)))
        // 只是占位场收放（流到头了 ghostRings 变 0）不算换场：格子位置不动，不重放
        assertEquals(FieldChange.Same, fieldChange(WallField.Expanding(30), WallField.Expanding(30, ghostRings = 0)))
    }
}
