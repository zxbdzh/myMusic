package com.github.mytv.music

import com.github.mytv.music.data.share.ShareAudioPreparer
import com.github.mytv.music.data.share.ShareLyricLine
import com.github.mytv.music.data.share.ShareMetadata
import com.github.mytv.music.data.share.ShareMode
import com.github.mytv.music.data.share.ShareQuality
import com.github.mytv.music.data.share.ShareServiceClient
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * #638「分享上传很慢」的分段诊断：不需要生产账号，音频源和分享服务都用本机 MockWebServer。
 *
 * 一次在线分享在客户端由两段网络传输组成：
 * 1. 准备：把**整曲**从音频源下载到本地临时文件（[ShareAudioPreparer]）；
 * 2. 上传：把同一份**整曲**字节 PUT 给分享服务（[ShareServiceClient.create]）。
 *
 * 所以点一下分享，同一首歌的字节至少要走两遍——本地已经下载过这首歌时，第 1 段是纯浪费
 * （[com.github.mytv.music.data.share.reusableShareAudio] 负责跳过它）。
 *
 * 确切限制：本机环回只能证明「两段各传一次整曲」这个结构，量不出真实速率。生产上的总耗时
 * 取决于音频源 CDN 的下行和分享服务的上行，没有生产账号无法在这里复现具体秒数。
 */
class ShareUploadSegmentsTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private val audioSource = MockWebServer()
    private val shareServer = MockWebServer()

    @Before
    fun setUp() {
        audioSource.start()
        shareServer.start()
    }

    @After
    fun tearDown() {
        audioSource.close()
        shareServer.close()
    }

    @Test
    fun onePublishMovesTheWholeTrackTwice() = runTest {
        val payload = ByteArray(PAYLOAD_BYTES) { (it % 251).toByte() }
        audioSource.enqueue(MockResponse.Builder().body(Buffer().write(payload)).build())
        // 服务端先建记录（awaiting_upload），再接收音频（processing）
        shareServer.enqueue(json(201, """{"id":"share-1","status":"awaiting_upload"}"""))
        shareServer.enqueue(json(202, """{"id":"share-1","status":"processing"}"""))

        // 第 1 段：准备（下载整曲）
        val preparer = ShareAudioPreparer(temporary.root.resolve("share"), OkHttpClient())
        val prepareStarted = System.nanoTime()
        val file = preparer.prepare(audioSource.url("/song.mp3").toString(), "mp3")
        val prepareMs = (System.nanoTime() - prepareStarted) / 1_000_000

        // 第 2 段：上传整曲
        var uploaded = 0L
        val client = ShareServiceClient(shareServer.url("/").toString(), TOKEN, OkHttpClient())
        val uploadStarted = System.nanoTime()
        client.create(
            idempotencyKey = "share-segments",
            metadata = metadata(),
            audio = file,
            audioType = "audio/mpeg",
            onProgress = { done, _ -> uploaded = done },
        )
        val uploadMs = (System.nanoTime() - uploadStarted) / 1_000_000

        // 两段都必须是完整整曲：少一个字节就是截断，服务端转码会失败
        assertEquals(PAYLOAD_BYTES.toLong(), file.length())
        assertEquals(PAYLOAD_BYTES.toLong(), uploaded)
        // 音频源只被访问一次（不复用本地下载时，这一趟每次分享都要重走）
        assertEquals(1, audioSource.requestCount)
        // 分享服务收到「建记录 + 上传音频」两条请求，没有多余的重传
        assertEquals("POST", shareServer.takeRequest().method)
        assertEquals("PUT", shareServer.takeRequest().method)
        assertTrue(shareServer.requestCount == 2)

        println(
            "分享分段诊断：准备(下载整曲)=${prepareMs}ms，上传(整曲)=${uploadMs}ms，" +
                "整曲=${PAYLOAD_BYTES}B（本机环回，仅证明两段各传一次整曲）",
        )
    }

    private fun metadata() = ShareMetadata(
        title = "Blue Hour",
        artists = "A. Example",
        sourceId = "catalog",
        trackId = "track-1",
        quality = ShareQuality.High,
        template = "rushed",
        cardSquare = false,
        mode = ShareMode.Full,
        durationMs = 180_000,
        lyrics = listOf(ShareLyricLine(text = "Blue hour", atMs = 1_000, endMs = 4_000)),
        selectedLineIndexes = listOf(0),
    )

    private fun json(code: Int, body: String) = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private companion object {
        const val TOKEN = "local-test-token"
        const val PAYLOAD_BYTES = 1_000_000
    }
}
