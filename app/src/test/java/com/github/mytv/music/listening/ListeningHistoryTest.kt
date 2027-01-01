package com.github.mytv.music.listening

import android.app.Application
import com.github.mytv.music.data.Song
import com.github.mytv.music.playback.QueueStore
import com.github.mytv.music.playback.SavedCursor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], manifest = Config.NONE, application = Application::class)
class ListeningHistoryTest {
    @Test fun speedSurvivesReopeningAndIsSeparateForEachProfile() {
        val history = ListeningHistory(context)
        history.speed = 1.75f
        history.switch("test-a", "A")
        assertEquals(1f, history.speed, 0f)
        history.speed = 2.5f
        history.switch("test-b", "B")
        assertEquals(1f, history.speed, 0f)
        history.speed = 3f

        val reopened = ListeningHistory(context)
        assertEquals(3f, reopened.speed, 0f)
        reopened.switch("test-a", "A")
        assertEquals(2.5f, reopened.speed, 0f)
        reopened.switch("", "")
        assertEquals(1.75f, reopened.speed, 0f)
    }

    private val context get() = RuntimeEnvironment.getApplication()
    private val song = Song(source = FANQIE, id = "7143038691944959011-1", name = "第 1 章",
        albumId = "7143038691944959011", url = "file:///private.m4a", extra = mapOf("profile" to "guest", "tone" to "4"))

    // 已收到的远端停点不能被暂停队列在退出时保存的旧游标覆盖。
    @Test fun staleCursorCannotReplaceIncomingChapter() {
        val history = ListeningHistory(context)
        history.save(song, 45000, 100000)
        val mark = Mark("2", 63817, 112000, "12", 1000, "a".repeat(32), emptyMap())
        history.receive(song.albumId, mark)
        history.save(song, 46000, 100000)
        val point = ListeningHistory(context).point(song.albumId)!!
        assertEquals("7143038691944959011-2", point.chapter.id)
        assertEquals(63817L, point.positionMs)
        assertEquals("12", point.chapter.extra["tone"])
        history.save(song, 0, 0, advance = true)
        assertEquals(0L, history.point(song.albumId)!!.positionMs)
    }
    @Test fun importedProgressIsNotOverwrittenByOrdinarySaveOrRepublished() {
        val history = ListeningHistory(context)
        val mark = Mark("2", 63817, 112000, "12", 1000, "a".repeat(32), emptyMap())
        var publications = 0
        history.onSave = { publications++ }
        history.receive(song.albumId, mark)
        val imported = history.point(song.albumId)!!.chapter

        // 跟来的位置之前：旧游标不算本机进度。
        history.save(imported.copy(id = song.id.replace("-1", "-2")), 60000, 112000)
        val restored = ListeningHistory(context).point(song.albumId)!!
        assertEquals(63817L, restored.positionMs)
        assertEquals("true", restored.chapter.extra["imported"])
        assertEquals(0, publications)

        // 超过跟来的位置：自己继续听的进度，要照常发布。
        history.save(imported.copy(id = song.id.replace("-1", "-2"),
            extra = mapOf("profile" to "guest", "tone" to "12")), 70000, 112000)
        val moved = ListeningHistory(context).point(song.albumId)!!
        assertEquals(70000L, moved.positionMs)
        assertNull(moved.chapter.extra["imported"])
        assertEquals(1, publications)
    }

    @Test fun importedProgressYieldsToAManualSeek() {
        val history = ListeningHistory(context)
        var publications = 0
        history.onSave = { publications++ }
        history.receive(song.albumId, Mark("2", 63817, 112000, "12", 1000, "a".repeat(32), emptyMap()))
        val imported = history.point(song.albumId)!!.chapter

        // 往回拖：主动操作也算本机进度，imported 要摘掉，否则往后每次保存都会被「没越过跟来的位置」挡住。
        history.save(imported, 20000, 112000, advance = true)
        val seeked = ListeningHistory(context).point(song.albumId)!!
        assertEquals(20000L, seeked.positionMs)
        assertNull(seeked.chapter.extra["imported"])
        assertEquals(1, publications)
    }

    @Test fun remoteProgressReplacesAnAlreadyPlayingBook() {
        val history = ListeningHistory(context)
        history.save(song, 45000, 100000)
        val remote = Mark("2", 63817, 112000, "12", System.currentTimeMillis() + 10_000, "b".repeat(32), emptyMap())
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        val accounts = com.github.mytv.music.data.webdav.WebDavAccountStore(context, com.github.mytv.music.data.sync.SecretStore(context))
        val sync = ListeningSync(context, scope, history, accounts) { _, _ -> }

        sync.merge(listOf(ProgressFile(remote.device, mapOf(song.albumId to remote))))

        assertEquals("${song.albumId}-2", history.point(song.albumId)!!.chapter.id)
        assertEquals(63817L, history.point(song.albumId)!!.positionMs)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test fun changingVoiceUsesTheSameOccurrenceOrWarnsAboutTheEstimate() {
        val old = "[00:01.00]重复\n[00:10.00]其他\n[00:20.00]重复"
        val next = "[00:02.00]重复\n[00:13.00]其他\n[00:27.00]重复"
        assertEquals(27000L to false, tonePosition(old, next, 22500, 30000, 40000))
        assertEquals(30000L to true, tonePosition(old, "", 22500, 30000, 40000))
        assertEquals(0L to true, tonePosition("", "", 100, 0, 500))
    }

    @Test fun editionsAndAccountsStaySeparateEvenWhenALateCallbackArrives() {
        val history = ListeningHistory(context)
        history.save(song, 12000, 30000)
        history.save(song, 0, 0)
        history.save(song.copy(albumId = "7281195245084691518", id = "7281195245084691518-1"), 7000, 50000)
        assertEquals(2, history.points.value.size)
        assertEquals(12000L, history.point(song.albumId)!!.positionMs)
        assertEquals("", history.point(song.albumId)!!.chapter.url)
        history.switch("test-user", "")
        history.save(song, 13000, 30000)
        assertTrue(history.points.value.isEmpty())
        history.speed = 1.5f
        history.switch("", "")
        assertEquals(1f, history.speed)
        assertEquals(12000L, ListeningHistory(context).point(song.albumId)!!.positionMs)
        history.save(song.copy(id = "7143038691944959011-2"), 0, 0, advance = true)
        assertEquals(0L, history.point(song.albumId)!!.positionMs)
    }

    @Test fun chapterCacheUrlsAreNeverRestoredAsLocalMusic() = runBlocking {
        val history = ListeningHistory(context)
        val music = QueueStore(context)
        val local = song.copy(source = "local", id = "file", extra = emptyMap())
        music.saveQueue(listOf(local))
        music.saveCursor(SavedCursor(local.key, positionMs = 3000, shuffle = true))
        history.books.saveQueue(listOf(song))
        history.books.saveCursor(SavedCursor(song.key, positionMs = 29999, durationMs = 30000))
        history.switch("test", "")
        assertNull(history.books.load())
        history.switch("", "")
        val saved = history.books.load()!!
        assertEquals(29999L, saved.cursor.positionMs)
        assertEquals("", saved.current.url)
        assertEquals("4", saved.current.extra["tone"])
        assertEquals(local, music.load()!!.current)
        assertTrue(music.load()!!.cursor.shuffle)
    }
}
