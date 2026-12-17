package com.github.mytv.music.listening

import com.github.mytv.music.data.webdav.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ListeningProgressTest {
    private val phone = "a".repeat(32)
    private val pc = "b".repeat(32)
    private val tv = "c".repeat(32)
    private val book = "7143038691944959011"
    private val first = Mark("7281195245084691518", 63817, 112000, "4", 100, phone, mapOf(phone to 1L))

    @Test fun newestDivergentBranchWinsAndEqualTimestampsUseDeviceOrder() {
        val older = first.copy(positionMs = 0, updated = 100).revise(phone, listOf(first))
        val newer = first.copy(chapter = "7281195245084691519", positionMs = 0, updated = 200).revise(pc, listOf(first))
        assertEquals(newer, latestMark(older, listOf(newer)))

        val tieFromPhone = first.copy(positionMs = 10, updated = 300, device = phone)
        val tieFromPc = first.copy(positionMs = 20, updated = 300, device = pc)
        assertEquals(phone, latestMark(tieFromPc, listOf(tieFromPhone))?.device)
        assertEquals(phone, latestMark(tieFromPhone, listOf(tieFromPc))?.device)
    }

    @Test fun onlyDeviceFilesInTheSelectedProfileAreExchanged() = runBlocking {
        val dav = FakeWebDavServer()
        MockWebServer().use { server ->
            server.dispatcher = dav
            server.start()
            val account = WebDavAccount(server.url("/dav/").toString(), "alice", "secret", "我的资料")
            val client = WebDavClient(account)
            val folder = ProgressFolder(client, "guest")
            assertTrue(folder.read().isEmpty())
            folder.write(ProgressFile(phone, mapOf(book to first)))
            val path = dav.fileNames().single()
            assertTrue(path.endsWith("/fanqie/v1/guest/$phone.json"))
            val raw = dav.file(path)!!
            assertFalse(raw.contains("secret") || raw.contains("alice") || raw.contains("title"))
            val fromPC = first.copy(chapter = "7281195245084691519", positionMs = 0, updated = 200).revise(pc, listOf(first))
            dav.putFromElsewhere(path.replace(phone, pc), Json.encodeToString(ProgressFile(pc, mapOf(book to fromPC))))
            assertEquals(fromPC, latestMark(null, folder.read().map { it.books.getValue(book) }))
            assertTrue(ProgressFolder(client, "d".repeat(64)).read().isEmpty())
            dav.putFromElsewhere(path, raw.replace(first.chapter, "../bad"))
            assertTrue(runCatching { folder.read() }.isFailure)
            assertEquals(1, dav.requests.count { it.method == "PUT" })
            client.http.connectionPool.evictAll()
        }
    }

    @Test fun aDroppedConnectionIsRetriedOnce() = runBlocking {
        var calls = 0
        val value = retryNetwork { if (++calls == 1) throw WebDavException(WebDavErrorKind.Network, "连接超时") else "ok" }
        assertEquals("ok", value)
        assertEquals(2, calls)
    }

    @Test fun otherErrorsAreNotRetried() = runBlocking {
        var calls = 0
        val failure = runCatching {
            retryNetwork<Unit> {
                calls++
                throw WebDavException(WebDavErrorKind.Unauthorized, "密码不对")
            }
        }
        assertEquals(1, calls)
        assertEquals(WebDavErrorKind.Unauthorized, (failure.exceptionOrNull() as WebDavException).kind)
    }
}
