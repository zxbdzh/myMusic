package com.github.mytv.music.data.update

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.github.mytv.music.data.GithubMirror
import com.github.mytv.music.data.GithubMirrors
import com.github.mytv.music.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/** 拦截所有请求，清单、探测和正文均不出设备。 */
internal class UpdateDownloadFixture(private val context: Context) {
    val bytes = ByteArray(100_000) { (it * 31 + it / 256).toByte() }
    val cut = bytes.size * 4 / 5
    val digest = UpdateInstallPolicy.sha256(bytes)
    val requests = mutableListOf<Request>()
    val progress = mutableListOf<Float>()
    lateinit var repo: UpdateRepository

    suspend fun run(beforeDownload: () -> Unit = {}, reply: (Int) -> Response.Builder): Boolean {
        context.getSharedPreferences("mymusic_mirrors", Context.MODE_PRIVATE).edit()
            .putLong("mirror_list_at", System.currentTimeMillis()).apply()
        val manifest = """{"schema":"mymusic.update","versionCode":999999,"versionName":"fixture",
            "apk":{"url":"https://test.invalid/app.apk","size":${bytes.size},"sha256":"$digest"}}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val builder = when {
                request.method == "HEAD" -> response(200)
                request.url.encodedPath.endsWith("/update.json") -> response(200, manifest.toResponseBody())
                else -> {
                    requests += request
                    progress += repo.state.value.progress
                    reply(requests.size)
                }
            }
            builder.request(request).protocol(Protocol.HTTP_1_1).message("fixture").build()
        }.build()
        repo = UpdateRepository(context, SettingsStore(context), client)
        check(repo.check(manual = true)) { repo.state.value.error }
        beforeDownload()
        return repo.download()
    }

    fun response(code: Int, body: ResponseBody = ByteArray(0).toResponseBody()) =
        Response.Builder().code(code).body(body)

    fun interrupted(onCut: () -> Unit = {}): Response.Builder {
        val source = object : ForwardingSource(Buffer().write(bytes, 0, cut)) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = super.read(sink, byteCount)
                if (n >= 0) return n
                onCut()
                throw IOException("模拟 80% 断线")
            }
        }
        return response(200, source.buffer().asResponseBody(contentLength = bytes.size.toLong()))
            .header("ETag", "\"fixture\"")
    }

    fun slow(): Response.Builder {
        val source = object : ForwardingSource(Buffer().write(bytes)) {
            private var delayed = false
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (!delayed) {
                    delayed = true
                    SystemClock.sleep(GithubMirrors.SPEED_GATE_MS + 100L)
                }
                return super.read(sink, minOf(8_000L, byteCount))
            }
        }
        return response(200, source.buffer().asResponseBody(contentLength = bytes.size.toLong()))
    }

    fun partial(
        range: String = "bytes $cut-${bytes.lastIndex}/${bytes.size}",
        data: ByteArray = bytes,
        start: Int = cut,
    ) = response(206, data.copyOfRange(start, data.size).toResponseBody()).header("Content-Range", range)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class UpdateDownloadTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val f = UpdateDownloadFixture(context)

    private fun assertComplete() {
        val state = f.repo.state.value
        assertEquals(UpdatePhase.Ready, state.phase)
        assertEquals(1f, state.progress, 0f)
        assertArrayEquals(f.bytes, state.file!!.readBytes())
    }

    private fun assertBlocked() {
        val state = f.repo.state.value
        assertEquals(UpdatePhase.Error, state.phase)
        assertNull(state.file)
        assertFalse(state.permissionRequired)
        assertFalse(context.filesDir.resolve("updates/myMusic-fixture.apk").exists())
    }

    @Test fun resumesAtEightyPercentOnAnotherRoute() = runBlocking {
        assertTrue(f.run { if (it == 1) f.interrupted() else f.partial() })
        assertEquals(listOf(null, "bytes=80000-"), f.requests.map { it.header("Range") })
        assertNotEquals(f.requests.first().url.host, f.requests.last().url.host)
        assertEquals("\"fixture\"", f.requests.last().header("If-Range"))
        assertEquals(listOf(0f, 0.8f), f.progress)
        assertComplete()
    }

    @Test fun slowRouteKeepsBytesAlreadyWritten() = runBlocking {
        assertTrue(f.run { if (it == 1) f.slow() else f.partial("bytes 8000-99999/100000", start = 8000) })
        assertEquals(listOf(null, "bytes=8000-"), f.requests.map { it.header("Range") })
        assertComplete()
    }

    @Test fun ignoredRangeReplacesThePrefixWithoutAnotherRequest() = runBlocking {
        assertTrue(f.run { if (it == 1) f.interrupted() else f.response(200, f.bytes.toResponseBody()) })
        assertEquals(2, f.requests.size)
        assertComplete()
    }

    private fun assertRestart(reply: () -> Response.Builder) = runBlocking {
        assertTrue(f.run {
            when (it) {
                1 -> f.interrupted()
                2 -> reply()
                else -> f.response(200, f.bytes.toResponseBody())
            }
        })
        assertEquals(listOf(null, "bytes=80000-", null), f.requests.map { it.header("Range") })
        assertEquals(f.requests[1].url, f.requests[2].url)
        assertEquals(listOf(0f, 0.8f, 0f), f.progress)
        assertComplete()
    }

    @Test fun rangeRejected() = assertRestart { f.response(416) }
    @Test fun wrongOffset() = assertRestart { f.partial("bytes 79999-99999/100000") }
    @Test fun wrongSize() = assertRestart { f.partial("bytes 80000-99999/100001") }
    @Test fun changedTag() = assertRestart { f.partial().header("ETag", "\"other\"") }
    @Test fun corruptTail() = assertRestart { f.partial(data = ByteArray(f.bytes.size)) }
    @Test fun wrongTailLength() = assertRestart { f.partial(data = f.bytes.copyOf(f.bytes.size - 1)) }

    @Test fun cancellationStopsBeforeFailover() = runBlocking {
        assertFalse(f.run { f.interrupted { f.repo.cancelDownload() } })
        assertEquals(1, f.requests.size)
        assertEquals("下载已取消", f.repo.state.value.error)
        assertBlocked()
    }

    @Test fun cancellationDuringVerificationNeverPublishesReady() = runBlocking {
        val success = f.run(beforeDownload = {
            launch(Dispatchers.Unconfined) {
                f.repo.state.first { it.phase == UpdatePhase.Verifying || it.phase == UpdatePhase.Error }
                f.repo.cancelDownload()
            }
        }) { f.response(200, f.bytes.toResponseBody()) }
        assertFalse(success)
        assertEquals(1, f.requests.size)
        assertBlocked()
    }

    @Test fun secondRoundKeepsPartialFileAcrossUnavailableRoutes() = runBlocking {
        val count = GithubMirrors.candidates(context, "https://test.invalid/app.apk", GithubMirror.Auto).size
        assertTrue(f.run {
            when (it) {
                1 -> f.interrupted()
                count + 1 -> f.partial()
                else -> f.response(503)
            }
        })
        assertEquals(count + 1, f.requests.size)
        assertTrue(f.requests.drop(1).all { it.header("Range") == "bytes=80000-" })
        assertComplete()
    }

    @Test fun wrongFileOfCorrectSizeNeverBecomesReady() = runBlocking {
        assertFalse(f.run { f.response(200, ByteArray(f.bytes.size).toResponseBody()) })
        assertTrue(f.repo.state.value.error.contains("SHA-256"))
        assertBlocked()
    }

    @Test fun everyRouteFailsExactlyTwice() = runBlocking {
        assertFalse(f.run { f.response(503) })
        val attempts = f.requests.groupingBy { it.url }.eachCount()
        val routes = GithubMirrors.candidates(context, f.repo.state.value.info!!.url, GithubMirror.Auto)
        assertEquals(routes.size, attempts.size)
        assertEquals(setOf(2), attempts.values.toSet())
        assertBlocked()
    }
}
