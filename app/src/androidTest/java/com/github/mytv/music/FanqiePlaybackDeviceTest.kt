package com.github.mytv.music.listening

import android.media.MediaPlayer
import android.net.Uri
import com.github.mytv.music.MyMusicApp
import kotlinx.coroutines.Dispatchers
import com.github.mytv.music.ui.UiEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

class FanqiePlaybackDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MyMusicApp
    private val arguments get() = InstrumentationRegistry.getArguments()

    @Test fun prepareLayout() = runBlocking {
        assumeTrue(app.packageName.endsWith(".listeningtest") && arguments.containsKey("layout"))
        app.settings.playerVolume(0)
        app.settings.layoutMode(arguments.getString("layout")!!)
        app.settings.startupTab("listening")
        Unit
    }

    @Test fun guestBrowsing() = runBlocking {
        assumeTrue(app.packageName.endsWith(".listeningtest") && arguments.getString("listen") == "yes")
        val api = app.fanqie
        val home = api.call("browse", "page" to "home").objects("sections")
        check(home.any { it.optString("morePage") == "rank" && it.objects("shows").isNotEmpty() })
        check(home.any { it.optString("morePage") == "discover:5" })
        check(api.call("browse", "page" to "shelf").objects("sections").first().has("empty"))
        check(api.call("browse", "page" to "listen").objects("sections").first().has("empty"))
        val book = api.call("search", "query" to "十日终焉", "text" to true).objects("shows").first()
        val id = book.getString("id")
        check(api.call("related", "id" to id).objects("shows").isNotEmpty())
        check(api.call("comments", "id" to id).has("comments"))
        check(api.call("station", "id" to "tab:5").objects("items").any { it.has("showId") })
    }

    @Test fun listeningQueue() = runBlocking {
        assumeTrue(app.packageName.endsWith(".listeningtest") && arguments.getString("listen") == "yes")
        app.settings.playerVolume(0)
        val model = withContext(Dispatchers.Main) { app.musicViewModel.also { it.onUiLaunched(true) } }
        suspend fun await(label: String, check: () -> Boolean) {
            try {
                withTimeout(40000) { model.state.first { check() } }
            } catch (e: Exception) {
                val ui = model.state.value
                error("$label playing=${ui.playing} duration=${ui.duration} notice=${ui.playbackNotice} error=${ui.error}")
            }
            android.util.Log.i("FanqieTest", label)
        }
        val api = app.fanqie
        val book = api.call("search", "query" to "十日终焉", "text" to true).objects("shows").first()
        val id = book.getString("id")
        val detail = api.call("detail", "id" to id)
        val chapters = detail.objects("chapters")
        val first = chapterSong(detail, chapters.first())
        val second = chapterSong(detail, chapters[1])
        val stream = api.playableStream("", first, app.cacheDir)
        // 只在独立测试包登记本地曲目，校验音乐队列恢复不依赖外部音乐平台。
        val local = app.localLibrary.addOpenedFile(Uri.fromFile(File(Uri.parse(stream.url).path!!))).song
        fun ui() = model.state.value
        withContext(Dispatchers.Main) { model.play(local) }
        await("local") { ui().playing && ui().current?.key == local.key && ui().duration > 0 }
        val rejected = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(15000) { model.events.first { it is UiEvent.Message && it.text.contains("重新选章") } }
        }
        withContext(Dispatchers.Main) { model.playBook(id, "$id-missing") }
        rejected.await()
        check(ui().playing && ui().current?.key == local.key)
        withContext(Dispatchers.Main) { model.seek(28000) }
        delay(800)
        withContext(Dispatchers.Main) { model.playBook(id, first.id, 45000) }
        await("chapter") { ui().playing && ui().current?.key == first.key && ui().duration > 0 }
        await("subtitle") { ui().lyricsKey == first.key && ui().lyrics.isNotBlank() }
        check(ui().queue.size == chapters.size)
        val reply = withContext(Dispatchers.Main) { model.orderSong(local, next = false) }
        check(reply.contains("切回音乐")) { "听书时点歌破坏了目录顺序" }
        check(ui().queue.all { it.isChapter })
        check(withContext(Dispatchers.Main) { model.orderSong(local, next = true) }.contains("切回音乐"))
        val musicSpeed = app.settings.state.first().playbackSpeed
        val bookSpeed = if (musicSpeed == 1.5f) 1.25f else 1.5f
        withContext(Dispatchers.Main) { model.setPlaybackSpeed(bookSpeed).join() }
        await("book speed") { ui().playbackSpeed == bookSpeed }
        withContext(Dispatchers.Main) { model.transport("play") }
        await("paused") { !ui().playing }
        check(app.listening.point(id)!!.positionMs in 44000..85000)
        withContext(Dispatchers.Main) { model.switchQueue() }
        await("music restored") { ui().playing && ui().current?.key == local.key }
        check(ui().playbackSpeed == musicSpeed)
        delay(1000)
        check(model.position.value in 26000..80000) { "music position=${model.position.value}" }
        withContext(Dispatchers.Main) { model.switchQueue() }
        await("book restored") { ui().playing && ui().current?.key == first.key }
        check(ui().playbackSpeed == bookSpeed)
        delay(1000)
        check(model.position.value in 44000..90000) { "book position=${model.position.value}" }
        withContext(Dispatchers.Main) { model.transport("play") }
        await("pause before voice change") { !ui().playing }
        val tone = if (ui().current?.extra?.get("tone") == "4") "0" else "4"
        withContext(Dispatchers.Main) { model.playBook(id, first.id, tone = tone) }
        await("voice") { ui().current?.extra?.get("tone") == tone && ui().duration > 0 }
        delay(1000)
        check(!ui().playing && model.position.value > 0)
        withContext(Dispatchers.Main) { model.transport("play") }
        await("play new voice") { ui().playing }
        withContext(Dispatchers.Main) { model.seek(ui().duration - 2200) }
        await("next chapter") { ui().current?.key == second.key && ui().playing && ui().current?.url?.isNotBlank() == true }
        delay(1800)
        withContext(Dispatchers.Main) { model.transport("play") }
        await("next paused") { !ui().playing }
        withTimeout(10000) {
            while (app.listening.books.load()?.current?.key != second.key) delay(100)
        }
        check(app.queueStore.load()?.current?.key == local.key)
        withContext(Dispatchers.Main) { model.seek(0) }
        delay(600)
        check(app.listening.point(id)?.positionMs == 0L)
        check(ui().queue.all { it.isChapter })
    }

    @Test fun twoEditions() = runBlocking {
        assumeTrue(app.packageName.endsWith(".listeningtest") && arguments.getString("listen") == "yes")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val api = app.fanqie
        check(api.available) { "听书组件不可用" }
        for (text in listOf(false, true)) {
            val book = api.call("search", "query" to "十日终焉", "text" to text).objects("shows").first()
            val detail = api.call("detail", "id" to book.getString("id"))
            val chapter = chapterSong(detail, detail.objects("chapters").first())
            val stream = api.playableStream("", chapter, context.cacheDir)
            val player = MediaPlayer()
            try {
                player.setVolume(0f, 0f)
                player.setDataSource(context, Uri.parse(stream.url))
                player.prepare()
                player.start()
                delay(1600)
                player.pause()
                check(player.currentPosition > 500)
                val point = player.duration / 2
                player.seekTo(point)
                delay(500)
                player.start()
                delay(1200)
                check(player.isPlaying && kotlin.math.abs(player.currentPosition - point) < 3500)
                android.util.Log.i("FanqieTest", "text=$text count=${detail.objects("chapters").size} length=${player.duration} resumed=${player.currentPosition}")
            } finally {
                player.release()
            }
        }
    }
}
