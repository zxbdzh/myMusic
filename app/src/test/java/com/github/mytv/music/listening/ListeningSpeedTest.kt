package com.github.mytv.music.listening

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.sync.SecretStore
import com.github.mytv.music.data.webdav.*
import kotlinx.coroutines.*
import mockwebserver3.MockWebServer
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], manifest = Config.NONE, application = Application::class, shadows = [TestSecrets::class])
class ListeningSpeedTest {
    private val dav = FakeWebDavServer()
    @Volatile private var offline = false
    @Volatile private var slowRead = false
    private val reading = CompletableDeferred<Unit>()
    private val pc = "f".repeat(32)
    private val path = "/dav/test/fanqie/v1/guest/"
    private val song = Song(source = FANQIE, id = "12-1", name = "测试", albumId = "12", extra = mapOf("profile" to "guest"))

    private class Client(context: Context, scope: CoroutineScope, account: WebDavAccount) {
        val history = ListeningHistory(context)
        val applied = mutableListOf<Float>()
        val accounts = WebDavAccountStore(context, SecretStore(context)).apply { save(account) }
        val sync = ListeningSync(context, scope, history, accounts, { applied.add(it) }) { _, _ -> }
        suspend fun refresh() = assertEquals(true, sync.refresh()?.await())
    }

    private fun scenario(test: suspend (Client, Client) -> Unit) = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (offline) return MockResponse.Builder().code(503).build()
                    if (slowRead && request.method == "GET" && request.url.encodedPath.endsWith(".speed.json")) {
                        reading.complete(Unit)
                        Thread.sleep(850)
                    }
                    return dav.dispatch(request)
                }
            }
            server.start()
            val account = WebDavAccount(server.url("/dav/").toString(), "alice", "secret", "test")
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            fun client(prefix: String) = Client(object : ContextWrapper(RuntimeEnvironment.getApplication()) {
                override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
            }, scope, account)
            val phone = client("phone")
            val tv = client("tv")
            try {
                withTimeout(15000) {
                    phone.sync.enable(true)
                    tv.sync.enable(true)
                    phone.refresh()
                    tv.refresh()
                    test(phone, tv)
                }
            } finally { scope.cancel() }
        }
    }

    @Test fun closingSyncDuringSlowResumeDoesNotStopLocalPlayback() = scenario { phone, tv ->
        phone.sync.selectSpeed(1.5f)
        phone.refresh()
        slowRead = true
        coroutineScope {
            val resume = async { tv.sync.beforeResume("12") { fail(it) } }
            reading.await()
            tv.sync.enable(false)
            assertTrue(resume.await())
        }
        assertEquals(1f, tv.history.speed)
        assertFalse(tv.sync.state.value.enabled)
    }

    @Test fun slowReadCannotStarveUploadOrRollBackAnotherManualChange() = scenario { phone, tv ->
        phone.sync.selectSpeed(1.25f)
        phone.refresh()
        slowRead = true
        val task = tv.sync.refresh()!!
        reading.await()
        tv.sync.selectSpeed(1.5f)
        assertTrue(task.await())
        assertEquals(listOf(1.5f), tv.applied)
        slowRead = false
        phone.refresh()
        assertEquals(1.5f, phone.history.speed)
    }

    @Test fun weakEtagsTriggerReadBackAndStrongEtagsProtectNewerVersion() = scenario { phone, _ ->
        dav.weakEtags = true
        phone.sync.selectSpeed(1.25f)
        phone.refresh()
        val file = dav.fileNames().single()
        dav.weakEtags = false
        phone.sync.selectSpeed(1.5f)
        phone.refresh()
        assertEquals(listOf("GET", "PUT", "GET"), dav.requests.takeLast(3).map { it.method })
        val saved = ListeningSpeed.decode(dav.file(file))!!
        val newer = saved.copy(value = 2.0, updated = saved.updated + 10000)
        dav.beforePut = { dav.putFromElsewhere(file, kotlinx.serialization.json.Json.encodeToString(newer)) }
        phone.sync.selectSpeed(0.75f)
        phone.refresh()
        assertTrue(phone.sync.state.value.message.contains("重试"))
        assertEquals(newer, ListeningSpeed.decode(dav.file(file)))
        phone.refresh()
        assertEquals(2f, phone.history.speed)
    }

    @Test fun concurrentManualChangesConvergeRegardlessOfUploadOrder() = scenario { phone, tv ->
        phone.sync.selectSpeed(1.5f)
        tv.sync.selectSpeed(1.25f)
        phone.refresh()
        tv.refresh()
        val winner = dav.fileNames().map { ListeningSpeed.decode(dav.file(it))!! }
            .maxWith(compareBy<ListeningSpeed> { it.updated }.thenBy { it.device })
        tv.refresh()
        phone.refresh()
        assertEquals(winner.value.toFloat(), phone.history.speed)
        assertEquals(phone.history.speed, tv.history.speed)
    }

    @Test fun invalidDesktopVersionAndWrongFileOwnerAreRejected() {
        val valid = """{"value":1.75,"updated":100,"device":"$pc"}"""
        assertEquals(ListeningSpeed(1.75, 100, pc), ListeningSpeed.decode(valid, pc))
        assertNull(ListeningSpeed.decode(valid, "a".repeat(32)))
        assertNull(ListeningSpeed.decode(valid.replace("1.75", "4")))
        assertNull(ListeningSpeed.decode(valid.replace("100", "0")))
    }

    @Test fun disconnectedResumeUsesLocalSpeedAndReconnectPublishesTheOriginalChoice() = scenario { phone, tv ->
        offline = true
        phone.history.save(song, 5000, 10000)
        phone.sync.selectSpeed(1.5f)
        var warning = ""
        assertTrue(phone.sync.beforeResume("12") { warning = it })
        assertTrue(warning.isNotEmpty())
        assertEquals(1.5f, phone.history.speed)
        assertEquals(5000L, phone.history.point("12")?.positionMs)
        offline = false
        phone.refresh()
        tv.refresh()
        assertEquals(1.5f, tv.history.speed)
    }

    @Test fun bothDirectionsAndProgressOnlyDoesNotPublishSpeed() = scenario { phone, tv ->
        assertTrue(dav.fileNames().isEmpty())
        phone.sync.selectSpeed(1.5f)
        phone.refresh()
        tv.refresh()
        assertEquals(listOf(1.5f), tv.applied)
        tv.sync.selectSpeed(1.25f)
        tv.refresh()
        phone.refresh()
        assertEquals(1.25f, phone.history.speed)
        val files = dav.fileNames().associateWith(dav::file)
        assertEquals(2, files.size)
        phone.history.save(song, 45000, 60000)
        phone.refresh()
        tv.refresh()
        assertEquals(45000L, tv.history.point("12")?.positionMs)
        assertEquals(files, files.keys.associateWith(dav::file))
        assertEquals(2, dav.requests.count { it.method == "PUT" && it.url.encodedPath.endsWith(".speed.json") })
    }

    @Test fun listeningOnlySpeedsSyncWithoutProgressOverwritingThem() = scenario { phone, tv ->
        for (value in listOf(1.75f, 2.5f, 3f)) {
            phone.sync.selectSpeed(value)
            phone.refresh()
            tv.refresh()
            assertEquals(value, tv.history.speed)
            assertEquals(value, tv.applied.last())
        }
        val file = dav.fileNames().single()
        val choice = dav.file(file)
        tv.history.save(song, 5000, 10000)
        tv.refresh()
        phone.refresh()
        assertEquals(3f, phone.history.speed)
        assertEquals(choice, dav.file(file))
        assertEquals(1, dav.fileNames().count { it.endsWith(".speed.json") })
    }

    @Test fun desktopTieAndUnsupportedSpeedNeverEchoTheRoundedValue() = scenario { phone, tv ->
        val time = System.currentTimeMillis() + 10000
        val other = "a".repeat(32)
        val desktop = """{"value":2.9,"updated":$time,"device":"$pc"}"""
        dav.putFromElsewhere("$path$pc.speed.json", desktop)
        dav.putFromElsewhere("$path$other.speed.json", """{"value":1.25,"updated":$time,"device":"$other"}""")
        phone.refresh()
        tv.refresh()
        assertEquals(3f, phone.history.speed)
        assertEquals(phone.history.speed, tv.history.speed)
        phone.history.save(song, 5000, 10000)
        phone.refresh()
        assertEquals(desktop, dav.file("$path$pc.speed.json"))
        assertFalse(dav.requests.any { it.method == "PUT" && it.url.encodedPath.endsWith(".speed.json") })
        tv.sync.selectSpeed(1.5f)
        tv.refresh()
        phone.refresh()
        assertEquals(1.5f, phone.history.speed)
    }

    @Test fun invalidOrUnreadableSpeedLeavesChaptersUsableAndOwnFileUntouched() = scenario { phone, tv ->
        phone.sync.selectSpeed(1.5f)
        phone.refresh()
        val own = dav.fileNames().single()
        dav.putFromElsewhere(own, "bad")
        dav.putFromElsewhere("$path$pc.speed.json", "x".repeat(1025))
        phone.history.save(song, 15000, 60000)
        phone.refresh()
        assertTrue(tv.sync.beforeResume("12") { fail(it) })
        assertEquals(15000L, tv.history.point("12")?.positionMs)
        assertEquals(1f, tv.history.speed)
        assertEquals("bad", dav.file(own))
    }

    @Test fun profilesAndDisabledSyncStayLocal() = scenario { phone, tv ->
        phone.sync.selectSpeed(1.25f)
        phone.refresh()
        tv.refresh()
        tv.sync.enable(false)
        tv.sync.selectSpeed(2f)
        assertNull(tv.sync.refresh())
        phone.refresh()
        assertEquals(1.25f, phone.history.speed)
        tv.history.switch("10001", "")
        assertEquals(1f, tv.history.speed)
        tv.sync.enable(true)
        tv.refresh()
        tv.sync.selectSpeed(0.75f)
        tv.refresh()
        tv.history.switch("", "")
        assertEquals(2f, tv.history.speed)
        assertNull(tv.sync.refresh())
        tv.sync.enable(true)
        tv.refresh()
        assertEquals(1.25f, tv.history.speed)
        assertEquals(2, dav.fileNames().size)
    }
}

// 仅替代 JVM 上不可用的 AndroidKeyStore，账号绑定、HTTP 传输和本机持久化均走正式实现。
@Implements(SecretStore::class, isInAndroidSdk = false)
class TestSecrets {
    @Implementation fun hasSecret(name: String) = true
    @Implementation fun saveSecret(name: String, value: String) = Unit
    @Implementation fun secret(name: String) = "secret"
}
