package com.github.mytv.music

import com.github.mytv.music.aggregate.CanonicalTrack
import com.github.mytv.music.aggregate.TrackMatcher
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.RepeatMode
import com.github.mytv.music.playback.QueueShuffleOrder
import com.github.mytv.music.ui.PlayNextEdit
import com.github.mytv.music.ui.PLAY_NEXT_LIMIT
import com.github.mytv.music.ui.capPlayNext
import com.github.mytv.music.ui.playNextEdits
import com.github.mytv.music.ui.playNextPicks
import com.github.mytv.music.ui.queuePosition
import com.github.mytv.music.ui.queueRanks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class QueuePlayNextTest {
    @Test
    fun `positions follow playback and never consume the shuffled order`() {
        val order = QueueShuffleOrder.of(intArrayOf(2, 0, 3, 1))
        val before = order.order().toList()
        repeat(3) {
            val ranks = queueRanks(4, true, order.order())
            assertEquals("第 1 首 · 当前歌曲", queuePosition(ranks, 2, 2, RepeatMode.Off))
            assertEquals("第 2 首 · 下一首播放", queuePosition(ranks, 2, 0, RepeatMode.Off))
            assertEquals("第 4 首 · 还要等 2 首", queuePosition(ranks, 2, 1, RepeatMode.Off))
            assertEquals("第 1 首 · 本轮已过", queuePosition(ranks, 3, 2, RepeatMode.Off))
            assertEquals("第 1 首 · 还要等 1 首", queuePosition(ranks, 3, 2, RepeatMode.All))
            assertEquals("第 1 首 · 下一首播放", queuePosition(ranks, 1, 2, RepeatMode.All))
            assertEquals("第 4 首 · 单曲循环中，不会自动切换", queuePosition(ranks, 3, 1, RepeatMode.One))
        }
        assertEquals(before, order.toList())
    }

    @Test
    fun `queue lookup agrees with each actual successor after mixed insertions`() {
        for (shuffle in listOf(false, true)) {
            val queue = QueueFixture(listOf("P", "A", "B", "T", "X"), "A",
                if (shuffle) listOf("A", "X", "P", "T", "B") else null)
            queue.schedule("T", "N1", "P", "N2", "A", "T")
            queue.assertPositions()
            queue.schedule("N2")
            queue.assertPositions()
        }
    }

    @Test
    fun `empty queue and unresolved shuffle do not invent a position`() {
        assertEquals(emptyList<Int>(), queueRanks(0, false, null)?.toList())
        assertEquals(null, queueRanks(3, true, null))
        assertEquals(null, queueRanks(3, true, intArrayOf(1, 2, 2)))
        assertEquals(null, queueRanks(3, true, intArrayOf(2, 1)))
        assertEquals("随机顺序待确定", queuePosition(null, 0, 1, RepeatMode.Off))
        val a = track("A")
        assertEquals(listOf(null), playNextPicks(listOf(a, a), emptyList(), emptyList()).map { it.queueIndex })
    }

    @Test
    fun `the same raw id on two unrelated sources is not a queue match`() {
        val a = track("1", "alpha")
        val b = track("1", "beta").copy(id = "other recording")
        val picks = playNextPicks(listOf(a, b, b), listOf(a.sources.single().song), listOf(a))
        assertEquals(listOf(0, null), picks.map { it.queueIndex })
    }

    @Test
    fun `last operation comes first, without replaying current or duplicating songs`() {
        val queue = QueueFixture(listOf("A", "D", "B"), current = "A")
        queue.schedule("B")
        queue.schedule("C")
        queue.schedule("C", "A")
        assertEquals(listOf("A", "C", "B", "D"), queue.visible)
    }

    @Test
    fun `a mixed selection keeps its order in both the list and shuffled playback`() {
        val queue = QueueFixture(
            listOf("P", "A", "B", "T", "X"),
            current = "A",
            shuffled = listOf("A", "X", "P", "T", "B"),
        )
        queue.schedule("T", "N1", "P", "N2", "A", "T")
        assertEquals(listOf("A", "T", "N1", "P", "N2", "B", "X"), queue.visible)
        assertEquals(listOf("A", "T", "N1", "P", "N2", "X", "B"), queue.playback)
    }

    @Test
    fun `a visibly adjacent song must still become next in shuffle`() {
        val queue = QueueFixture(listOf("A", "B", "C"), current = "A", shuffled = listOf("A", "C", "B"))
        queue.schedule("B")
        assertEquals(listOf("A", "B", "C"), queue.visible)
        assertEquals(listOf("A", "B", "C"), queue.playback)
    }

    @Test
    fun `lookup by song key retains the already queued version and its alternate sources`() {
        val existing = track("B")
        val alternate = track("Other", "different-source")
        val queued = existing.copy(sources = existing.sources + alternate.sources)
        val fresh = track("C")
        val picks = playNextPicks(
            listOf(alternate, existing, fresh),
            listOf(alternate.sources.single().song),
            listOf(queued),
        )
        assertEquals(listOf(0, null), picks.map { it.queueIndex })
        assertSame(queued, picks.first().track)
        assertSame(fresh, picks.last().track)
    }

    @Test
    fun `unshuffled consecutive new selections can be inserted in one call`() {
        val anchor = track("A")
        val selected = (1..200).map { track("B-$it") }
        val picks = playNextPicks(selected, listOf(anchor.sources.single().song), listOf(anchor))
        assertEquals(listOf(PlayNextEdit.Insert(1, selected)), playNextEdits(picks, 1, 0, shuffle = false))
    }

    @Test
    fun `select all is capped so a huge album is not moved song by song`() {
        val anchor = track("A")
        val selected = (1..565).map { track("B-$it") }
        val picks = playNextPicks(selected, listOf(anchor.sources.single().song), listOf(anchor))
        val (capped, skipped) = capPlayNext(picks)
        assertEquals(PLAY_NEXT_LIMIT, capped.size)
        assertEquals(565 - PLAY_NEXT_LIMIT, skipped)
        assertEquals(listOf(PlayNextEdit.Insert(1, selected.take(PLAY_NEXT_LIMIT))), playNextEdits(capped, 1, 0, shuffle = false))
    }

    private class QueueFixture(labels: List<String>, private val current: String, shuffled: List<String>? = null) {
        private val tracks = labels.map { track(it) }.toMutableList()
        private var shuffleOrder = shuffled?.let { QueueShuffleOrder.of(it.map(labels::indexOf).toIntArray()) }
        val visible: List<String> get() = tracks.map { it.id }
        val playback: List<String> get() = shuffleOrder?.toList()?.map { tracks[it].id } ?: visible

        fun assertPositions() {
            val order = shuffleOrder
            val ranks = requireNotNull(queueRanks(tracks.size, order != null, order?.order()))
            val start = visible.indexOf(current)
            var at = start
            var distance = 0
            while (at in tracks.indices) {
                val status = when (distance) {
                    0 -> "当前歌曲"
                    1 -> "下一首播放"
                    else -> "还要等 ${distance - 1} 首"
                }
                assertEquals("第 ${playback.indexOf(visible[at]) + 1} 首 · $status", queuePosition(ranks, start, at, RepeatMode.Off))
                at = order?.getNextIndex(at) ?: (at + 1)
                distance++
            }
            assertEquals(tracks.size - playback.indexOf(current), distance)
        }

        fun schedule(vararg labels: String) {
            val picks = playNextPicks(labels.map { track(it) }, tracks.map { it.sources.first().song }, tracks)
            for (edit in playNextEdits(picks, tracks.size, visible.indexOf(current), shuffleOrder != null)) {
                when (edit) {
                    is PlayNextEdit.Move -> {
                        tracks.add(edit.to, tracks.removeAt(edit.from))
                        shuffleOrder = shuffleOrder?.cloneAndMove(edit.from, edit.from + 1, edit.to) as QueueShuffleOrder?
                    }
                    is PlayNextEdit.Insert -> {
                        tracks.addAll(edit.at, edit.tracks)
                        shuffleOrder = shuffleOrder?.cloneAndInsert(edit.at, edit.tracks.size) as QueueShuffleOrder?
                    }
                }
            }
        }
    }

    private companion object {
        fun track(label: String, provider: String = "test") = TrackMatcher.singleSource(
            Song(id = label, name = label, source = provider), provider,
        ).copy(id = label)
    }
}
