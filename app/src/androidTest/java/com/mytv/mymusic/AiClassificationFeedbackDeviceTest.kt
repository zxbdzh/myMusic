package com.mytv.mymusic

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mytv.mymusic.data.Song
import com.mytv.mymusic.data.ai.AiGenre
import com.mytv.mymusic.data.ai.AiSettings
import com.mytv.mymusic.ui.AiClassificationProgress
import com.mytv.mymusic.ui.MusicViewModel
import com.mytv.mymusic.ui.UiEvent
import fi.iki.elonen.NanoHTTPD
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiClassificationFeedbackDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<MyMusicApp>()
    private val server = ClassificationServer()
    private val song = Song(id = UUID.randomUUID().toString(), name = "分类进度测试", source = "local")
    private lateinit var model: MusicViewModel
    private lateinit var previousSettings: AiSettings
    private var previousPlaylistIds = emptySet<String>()

    @Before
    fun setUp() = runBlocking {
        previousSettings = app.settings.state.first().ai
        previousPlaylistIds = app.database.library().playlistsOnce().map { it.id }.toSet()
        server.start()
        app.settings.saveAiSettings(
            AiSettings(
                enabled = true,
                baseUrl = "http://127.0.0.1:${server.listeningPort}/v1",
                model = "fixture",
                autoClassifyOnFavorite = true,
            ),
        )
        model = withContext(Dispatchers.Main) { app.musicViewModel }
        compose.setContent {
            val pending by model.aiClassifying.collectAsState()
            MaterialTheme { AiClassificationProgress(pending.values) }
        }
    }

    @After
    fun tearDown() = runBlocking {
        server.release.countDown()
        withContext(Dispatchers.Main) { model.removeFavorite(song).await() }
        app.settings.saveAiSettings(previousSettings)
        app.database.dao().clearTombstone("favorite", song.key)
        app.database.library().playlistsOnce()
            .filter { it.id !in previousPlaylistIds && it.name == AiGenre.Jazz.playlistName }
            .forEach { app.database.library().deletePlaylist(it.id) }
        server.stop()
    }

    @Test
    fun progressStaysVisibleUntilClassificationCompletes() = runBlocking {
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(10_000) { model.events.first { it is UiEvent.AiClassified } }
        }
        withContext(Dispatchers.Main) { model.addFavorite(song).join() }
        assertTrue(server.entered.await(5, TimeUnit.SECONDS))
        assertNotNull(app.database.dao().savedSong("favorite", song.key))
        compose.onNodeWithText("已收藏，AI 正在为「${song.title}」分类…").assertIsDisplayed()
        server.release.countDown()
        val event = result.await() as UiEvent.AiClassified
        // 本地歌的来源显示为「本地」，提示里带平台前缀（见 AiClassifyTextTest）
        assertEquals("AI 已归入「本地 · ${AiGenre.Jazz.playlistName}」", event.text)
        compose.waitUntil(5_000) { model.aiClassifying.value.isEmpty() }
    }

    @Test
    fun failureEndsProgressAndPreservesFavorite() = runBlocking {
        server.fail = true
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(10_000) { model.events.first { it is UiEvent.AiClassificationFailed } }
        }
        withContext(Dispatchers.Main) { model.addFavorite(song).join() }
        assertTrue(server.entered.await(5, TimeUnit.SECONDS))
        server.release.countDown()
        assertEquals(song.title, (result.await() as UiEvent.AiClassificationFailed).title)
        compose.waitUntil(5_000) { model.aiClassifying.value.isEmpty() }
        assertNotNull(app.database.dao().savedSong("favorite", song.key))
    }

    @Test
    fun cancellingAndRefavoritingDoesNotLoseTheNewProgress() = runBlocking {
        withContext(Dispatchers.Main) { model.addFavorite(song).join() }
        assertTrue(server.entered.await(5, TimeUnit.SECONDS))
        withTimeout(2_000) {
            withContext(Dispatchers.Main) { model.removeFavorite(song).await() }
        }
        assertTrue(model.aiClassifying.value.isEmpty())
        withContext(Dispatchers.Main) { model.addFavorite(song).join() }
        compose.waitUntil(5_000) { server.requests.get() == 2 }
        compose.onNodeWithText("已收藏，AI 正在为「${song.title}」分类…").assertIsDisplayed()
        server.release.countDown()
        compose.waitUntil(5_000) { model.aiClassifying.value.isEmpty() }
    }

    private class ClassificationServer : NanoHTTPD("127.0.0.1", 0) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        @Volatile var fail = false

        override fun serve(session: IHTTPSession): Response {
            session.parseBody(HashMap())
            requests.incrementAndGet()
            entered.countDown()
            release.await(15, TimeUnit.SECONDS)
            if (fail) return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "fixture failure")
            val content = """{"genre":"爵士","confidence":0.9,"reason":"测试"}"""
            return newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                """{"choices":[{"message":{"content":${Json.encodeToString(content)}}}]}""",
            )
        }
    }
}
