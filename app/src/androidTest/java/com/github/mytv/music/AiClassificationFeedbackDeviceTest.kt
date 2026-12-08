package com.github.mytv.music

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.mytv.music.data.Playlist
import com.github.mytv.music.data.ProviderInfo
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.ai.AiSettings
import com.github.mytv.music.data.native.BaseNativeProvider
import com.github.mytv.music.data.native.NativeProviders
import com.github.mytv.music.ui.AiClassificationProgress
import com.github.mytv.music.ui.MusicViewModel
import com.github.mytv.music.ui.UiEvent
import fi.iki.elonen.NanoHTTPD
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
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

/**
 * 收藏后的 AI 分类现在写平台云歌单，不再新建本机「AI 曲风」歌单。
 * 用一个假音源提供固定候选，只验证进度、成功/失败事件和实际写入的平台接口。
 *
 * 生产逻辑要求该平台有当前账号的 Cookie 才会启动分类，所以夹具写入一个只属于
 * 假音源的占位 Cookie；它不会发给任何真实平台，[TestCloudProvider] 也不联网。
 */
@RunWith(AndroidJUnit4::class)
class AiClassificationFeedbackDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<MyMusicApp>()
    private val server = ClassificationServer()
    private val provider = TestCloudProvider()
    private val song = Song(id = UUID.randomUUID().toString(), name = "分类进度测试", source = "test-cloud")
    private lateinit var model: MusicViewModel
    private lateinit var previousSettings: AiSettings
    private var previousCookie = ""

    @Before
    fun setUp() = runBlocking {
        NativeProviders.register(provider)
        previousSettings = app.settings.state.first().ai
        // 只用于让生产代码通过“已登录”守卫；假音源不会把 Cookie 发到网络
        previousCookie = app.settings.cookieSnapshot().cookies[provider.info.id].orEmpty()
        app.settings.cookie(provider.info.id, "auth=fake-classification-fixture")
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
        app.settings.cookie(provider.info.id, previousCookie)
        app.database.dao().clearTombstone("favorite", song.key)
        NativeProviders.unregister(provider.info.id)
        server.stop()
    }

    @Test
    fun progressStaysVisibleUntilCloudWriteCompletes() = runBlocking {
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(10_000) { model.events.first { it is UiEvent.AiClassified } }
        }
        withContext(Dispatchers.Main) { model.addFavorite(song).join() }
        assertTrue(server.entered.await(5, TimeUnit.SECONDS))
        assertNotNull(app.database.dao().savedSong("favorite", song.key))
        compose.onNodeWithText("已收藏，AI 正在为「${song.title}」分类…").assertIsDisplayed()
        server.release.countDown()
        val event = result.await() as UiEvent.AiClassified
        // 成功提示来自平台真实写入之后；歌单名和本次新增的 id 必须对得上
        assertTrue(event.text.contains("通勤"))
        assertEquals("cloud-1", event.playlistId)
        assertEquals(listOf("add:cloud-1:${song.id}"), provider.writes)
        compose.waitUntil(5_000) { model.aiClassifying.value.isEmpty() }
    }

    @Test
    fun failureEndsProgressAndDoesNotWritePlatform() = runBlocking {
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
        // 模型失败时只保留收藏，不能假装已经写进平台
        assertTrue(provider.writes.isEmpty())
    }

    @Test
    fun cancellingAndRefavoritingDoesNotLoseTheNewProgress() = runBlocking {
        withContext(Dispatchers.Main) { model.addFavorite(song).join() }
        assertTrue(server.entered.await(5, TimeUnit.SECONDS))
        withTimeout(2_000) {
            withContext(Dispatchers.Main) { model.removeFavorite(song).await() }
        }
        // 取消是异步收尾：等进度条真的清掉，再收藏第二次
        compose.waitUntil(5_000) { model.aiClassifying.value.isEmpty() }
        withContext(Dispatchers.Main) { model.addFavorite(song).join() }
        compose.waitUntil(5_000) { server.requests.get() == 2 }
        compose.onNodeWithText("已收藏，AI 正在为「${song.title}」分类…").assertIsDisplayed()
        server.release.countDown()
        compose.waitUntil(5_000) { model.aiClassifying.value.isEmpty() }
    }

    /** 只给这次测试用的云歌单音源：候选固定为「通勤」，写入记录到 [writes]。 */
    private class TestCloudProvider : BaseNativeProvider(
        ProviderInfo("test-cloud", "测试云", userPlaylists = true, playlistWrite = true),
    ) {
        val writes = CopyOnWriteArrayList<String>()

        override suspend fun userPlaylists(cookie: String, page: Int, limit: Int): List<Playlist> =
            if (page == 1) {
                listOf(Playlist("cloud-1", "通勤", source = "test-cloud", trackCount = 3))
            } else {
                emptyList()
            }

        override fun playlistWritableFromAccountList(playlist: Playlist): Boolean = playlist.id == "cloud-1"

        override suspend fun playlistSongs(cookie: String, id: String): List<Song> = emptyList()

        override suspend fun addPlaylistTracks(cookie: String, playlistId: String, songs: List<Song>) {
            writes += "add:$playlistId:${songs.single().id}"
        }

        override suspend fun removePlaylistTracks(cookie: String, playlistId: String, songs: List<Song>) {
            writes += "remove:$playlistId:${songs.single().id}"
        }
    }

    private class ClassificationServer : NanoHTTPD("127.0.0.1", 0) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val requests = AtomicInteger()

        @Volatile
        var fail = false

        override fun serve(session: IHTTPSession): Response {
            session.parseBody(HashMap())
            requests.incrementAndGet()
            entered.countDown()
            release.await(15, TimeUnit.SECONDS)
            if (fail) return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "fixture failure")
            val content = """{"playlist_id":"cloud-1","confidence":0.9,"reason":"测试"}"""
            return newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                """{"choices":[{"message":{"content":${Json.encodeToString(content)}}}]}""",
            )
        }
    }
}
