package com.github.mytv.music.listening

import com.github.mytv.music.data.webdav.WebDavClient
import com.github.mytv.music.data.webdav.WebDavErrorKind
import com.github.mytv.music.data.webdav.WebDavException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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

// 只比较因果关系。向前重听也是新进度，设备时钟只用于展示。
internal fun mergeMarks(candidates: List<Mark>): List<Mark> {
    val unique = candidates.distinctBy { it.clock }
    val heads = unique.filter { a -> unique.none { b -> a !== b && b.covers(a) } }
    return heads.groupBy { it.chapter to it.positionMs }.values.map { group ->
        val last = group.maxBy { it.updated }
        if (group.size == 1) last else {
            val seen = group.flatMap { it.clock.keys }.associateWith { id -> group.maxOf { it.clock[id] ?: 0L } }
            last.copy(clock = seen)
        }
    }
}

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

    suspend fun read(): List<ProgressFile> = retryNetwork { readFolder() }

    private suspend fun readFolder(): List<ProgressFile> {
        val entries = try {
            client.list(path)
        } catch (error: WebDavException) {
            if (error.kind != WebDavErrorKind.NotFound) throw error
            client.ensureDirectory(path)
            client.list(path)
        }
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

    private suspend fun writeFile(file: ProgressFile) {
        val data = Json.encodeToString(file.checked(file.device)).toByteArray()
        require(data.size <= maxBytes)
        client.putBytes("$path${file.device}.json", data)
    }
}
