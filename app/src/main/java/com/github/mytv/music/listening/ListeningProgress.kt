package com.github.mytv.music.listening

import com.github.mytv.music.data.webdav.WebDavClient
import com.github.mytv.music.data.webdav.WebDavCondition
import com.github.mytv.music.data.webdav.WebDavErrorKind
import com.github.mytv.music.data.webdav.WebDavException
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

private val identifier = Regex("[0-9]{1,24}")
internal val deviceId = Regex("[a-f0-9]{32}")

@Serializable
internal data class Mark(
    val chapter: String,
    val positionMs: Long,
    val durationMs: Long,
    val tone: String,
    val updated: Long,
    val device: String,
    val clock: Map<String, Long>,
) {
    fun valid() = identifier.matches(chapter) && identifier.matches(tone) &&
        positionMs in 0..604800000 && durationMs in 0..604800000 && updated in 1..253402300799999 &&
        device in clock && clock.size <= 128 && clock.all { (id, rev) -> deviceId.matches(id) && rev in 1..9007199254740991 }

    fun same(other: Mark) = chapter == other.chapter && positionMs == other.positionMs

    fun covers(other: Mark) = other.clock.all { (id, n) -> (clock[id] ?: 0) >= n }

    fun revise(local: String, parents: List<Mark>): Mark {
        val seen = mutableMapOf<String, Long>()
        for (parent in parents) for ((id, n) in parent.clock) seen[id] = maxOf(n, seen[id] ?: 0)
        seen[local] = (seen[local] ?: 0) + 1
        return copy(device = local, clock = seen)
    }
}

internal fun latestMark(local: Mark?, candidates: List<Mark>): Mark? =
    (listOfNotNull(local) + candidates).maxWithOrNull(compareBy<Mark> { it.updated }.thenByDescending { it.device })

@Serializable
internal data class ListeningSpeed(val value: Double, val updated: Long, val device: String) {
    // 与桌面端 speed.go 一致，同毫秒取设备号较大者，和章节的平局规则相反。
    fun newerThan(old: ListeningSpeed?) = old == null || updated > old.updated ||
        updated == old.updated && device > old.device

    companion object {
        fun decode(raw: String?, expected: String? = null): ListeningSpeed? {
            if (raw == null) return null
            return runCatching { Json.decodeFromString<ListeningSpeed>(raw) }.getOrNull()?.takeIf {
                it.value in 0.5..3.0 && it.updated in 1..253402300799999 &&
                    deviceId.matches(it.device) && (expected == null || it.device == expected)
            }
        }
    }
}

internal data class SpeedExchange(val latest: ListeningSpeed? = null, val retry: Boolean = false)

@Serializable
internal data class ProgressFile(val device: String, val books: Map<String, Mark>) {
    fun checked(expected: String) = apply {
        require(device == expected && deviceId.matches(device) && books.size <= 5000)
        require(books.all { (book, m) -> identifier.matches(book) && m.device == device && m.valid() })
    }
}

/**
 * 手机切网回来时，连接池里的旧连接可能已经被网络中间的设备悄悄丢掉，第一次请求要干等到读超时。
 * 失败的那条连接 OkHttp 会自己丢掉，所以换条连接再试一次通常就好了；其他错误不重试。
 */
internal suspend fun <T> retryNetwork(block: suspend () -> T): T = try {
    block()
} catch (error: WebDavException) {
    if (error.kind != WebDavErrorKind.Network) throw error
    block()
}

internal class ProgressFolder(private val client: WebDavClient, profile: String) {
    private val path = client.account.pathInDirectory("fanqie/v1/$profile/")
    private val maxBytes = 2L * 1024 * 1024

    private var speedIds = emptyList<String>()

    suspend fun read(): List<ProgressFile> = retryNetwork { readFolder() }

    private suspend fun readFolder(): List<ProgressFile> {
        val entries = try {
            client.list(path)
        } catch (error: WebDavException) {
            if (error.kind != WebDavErrorKind.NotFound) throw error
            client.ensureDirectory(path)
            client.list(path)
        }
        speedIds = entries.asSequence().filter { !it.isCollection && it.name.endsWith(".speed.json") }
            .map { it.name.removeSuffix(".speed.json") }.filter(deviceId::matches).distinct().take(128).toList()
        val ids = entries.filterNot { it.isCollection }.mapNotNull {
            it.name.removeSuffix(".json").takeIf { id -> it.name.endsWith(".json") && deviceId.matches(id) }
        }.distinct()
        require(ids.size <= 128)
        return ids.map { id ->
            val data = client.read("$path$id.json", maxBytes = maxBytes)
            Json.decodeFromString<ProgressFile>(data.text()).checked(id)
        }
    }

    suspend fun write(file: ProgressFile) = retryNetwork { writeFile(file) }

    // 复用本轮进度目录。倍速失败不影响章节，读不到自己的旧版本时禁止盲写。
    suspend fun exchangeSpeed(device: String, currentChoice: () -> ListeningSpeed?): SpeedExchange {
        if (speedIds.isEmpty() && currentChoice()?.device != device) return SpeedExchange()
        val dav = WebDavClient(client.account, speedBase)
        val ownPath = "$path$device.speed.json"
        var best: ListeningSpeed? = null
        var retry = false
        var condition: WebDavCondition? = WebDavCondition.IfNoneMatchAny
        // 每个请求独立限时，少量并发避免慢设备挤掉上传时间。续听仍最多等两秒。
        for (group in speedIds.chunked(4)) {
            val results = coroutineScope {
                group.map { id -> async {
                    try { dav.read("$path$id.speed.json", maxBytes = 1024) }
                    catch (_: WebDavException) { null }
                } }.awaitAll()
            }
            for ((id, data) in group.zip(results)) {
                val remote = ListeningSpeed.decode(data?.text(), id)
                if (data == null) retry = true
                if (id == device) condition = if (remote == null) null else WebDavCondition.ifMatch(data?.etag)
                if (remote != null && remote.newerThan(best)) best = remote
            }
        }
        val local = currentChoice()
        if (local != null && local.device == device && local.newerThan(best)) {
            if (condition == null) return SpeedExchange(best, retry = true)
            currentCoroutineContext().ensureActive()
            try {
                dav.putBytes(ownPath, Json.encodeToString(local).toByteArray(), WebDavClient.JSON, condition)
                // 弱 ETag 不能用于 If-Match，写后核对实际版本。
                if (condition == WebDavCondition.None) {
                    val saved = ListeningSpeed.decode(dav.read(ownPath, maxBytes = 1024).text(), device)
                    if (saved != null && saved.newerThan(local)) best = saved
                    else if (saved != local) retry = true
                }
            } catch (_: WebDavException) { retry = true }
        }
        return SpeedExchange(best, retry)
    }

    private companion object {
        // 阻塞式 HTTP 还需要连接本身的时限，否则断网可能卡在默认的 40 秒读取上。
        val speedBase by lazy { WebDavClient.defaultBase.newBuilder().callTimeout(3, TimeUnit.SECONDS).build() }
    }

    private suspend fun writeFile(file: ProgressFile) {
        val data = Json.encodeToString(file.checked(file.device)).toByteArray()
        require(data.size <= maxBytes)
        client.putBytes("$path${file.device}.json", data)
    }
}
