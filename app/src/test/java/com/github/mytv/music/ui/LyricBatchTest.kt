package com.github.mytv.music.ui

import android.app.Application
import androidx.room.Room
import com.github.mytv.music.data.AppDatabase
import com.github.mytv.music.data.Song
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], manifest = Config.NONE, application = Application::class)
class LyricBatchTest {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).build()
    private val a = Song(id = "1", name = "北风", source = "demo")
    private val b = a.copy(id = "2")
    private val rows = batchTargets(listOf(a, b, a, Song()), { "owner" }, { null })
    private val manual = LyricChoice("selected", "手选", "[00:02]北风")
    @After fun close() = db.close()

    @Test fun duplicateAndDistinctRecordings() {
        assertEquals(listOf(a, b), rows.map { it.song })
        val two = batchTargets(listOf(a, a.copy(url = "file:test")), { "owner" }, { it.url.ifEmpty { null } })
        assertEquals(2, two.size)
    }

    @Test fun manualAndInstrumentalAreNeverRequested() = runBlocking {
        db.dao().saveLyricChoice(a, manual)
        db.dao().saveLyricChoice(b, LyricChoice.Instrumental)
        val batch = LyricBatch(db, { true }) { error("不应请求") }
        assertEquals(MatchState.Manual, batch.fill(rows[0]))
        assertEquals(MatchState.Instrumental, batch.fill(rows[1]))
    }

    @Test fun recheckDuringRequest() = runBlocking {
        val batch = LyricBatch(db, { true }) { db.dao().saveLyricChoice(it, manual); "[00:01]归途" }
        assertEquals(MatchState.Manual, batch.fill(rows.first()))
        assertNull(batch.cached(rows.first()))
        assertEquals(manual, db.dao().lyricChoice(a))
    }

    @Test fun retryOnlyMissing() = runBlocking {
        val requests = mutableListOf<String>()
        val batch = LyricBatch(db, { true }) {
            requests += it.id
            if (it == b && requests.size == 2) "[ti:无词]" else "[00:01.00]测试"
        }
        assertEquals(listOf(MatchState.Matched, MatchState.Pending), rows.map { batch.fill(it) })
        assertEquals(MatchState.Matched, batch.fill(rows[1]))
        assertEquals(MatchState.Matched, batch.fill(rows[0]))
        assertEquals(listOf("1", "2", "2"), requests)
        assertNull(batch.cached(rows[0].copy(owner = "other")))
    }

    @Test fun ownerChanged() = runBlocking {
        var valid = true
        val batch = LyricBatch(db, { valid }) { valid = false; "[00:01]测试" }
        assertTrue(runCatching { batch.fill(rows[0]) }.exceptionOrNull() is CancellationException)
        assertNull(batch.cached(rows[0]))
    }

    @Test fun rollbackWhenAccountChangesDuringCommit() = runBlocking {
        var checks = 0
        val batch = LyricBatch(db, { ++checks < 4 }) { "[00:01]测试" }
        assertTrue(runCatching { batch.fill(rows[0]) }.exceptionOrNull() is CancellationException)
        assertEquals(4, checks)
        assertNull(batch.cached(rows[0]))
    }

    @Test fun cancelStopsBeforeNextRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val attempts = mutableListOf<String>()
        val batch = LyricBatch(db, { true }) { attempts += it.id; started.complete(Unit); awaitCancellation() }
        val work = launch { rows.forEach { batch.fill(it) } }
        started.await()
        work.cancelAndJoin()
        assertEquals(listOf("1"), attempts)
        assertNull(batch.cached(rows[0]))
    }
}
