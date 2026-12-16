package com.github.mytv.music.listening

import com.github.mytv.music.MyMusicApp
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.github.mytv.music.data.ProviderInfo
import com.github.mytv.music.data.Song
import com.github.mytv.music.data.native.AudioQuality
import com.github.mytv.music.data.native.BaseNativeProvider
import com.github.mytv.music.data.native.PlayableStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

const val FANQIE = "fanqie"
val Song.isChapter get() = source == FANQIE

internal fun JSONObject.objects(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return List(array.length()) { array.optJSONObject(it) }.filterNotNull()
}

internal fun chapterSong(book: JSONObject, chapter: JSONObject, tone: String = "0") = Song(
    source = FANQIE, id = book.getString("id") + "-" + chapter.getString("id"),
    albumId = book.getString("id"), artist = book.getString("name"), album = book.optString("publisher"),
    name = chapter.getString("name"), cover = book.optString("imageUrl"), ext = "m4a",
    extra = mapOf("tone" to tone, "plain" to book.optString("plain"), "recorded" to book.optBoolean("recorded").toString()),
)

internal class ToneUnavailable : IOException("本章不支持这个音色")
class FanqieProvider(private val context: MyMusicApp) :
    BaseNativeProvider(ProviderInfo(id = FANQIE, name = "番茄小说", lyrics = true, loginRequired = false)) {
    private val component = File(context.applicationInfo.nativeLibraryDir, "libfanqie.so")
    val available by lazy { component.canExecute() && runCatching { context.assets.open("fanqie.js").close() }.isSuccess }
    private val secrets get() = context.secretStore
    @Volatile private var engine = if (available) FanqieEngine(context, secrets.secret(FANQIE).orEmpty()) else null
    val shelfRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)

    suspend fun authenticate(cookie: String): JSONObject {
        val candidate = FanqieEngine(context, cookie)
        try {
            val profile = if (cookie.isBlank()) JSONObject() else candidate.call("account", JSONObject())
            if (cookie.isNotBlank() && profile.optString("id") in setOf("", "fanqie", "0")) {
                throw IOException("未能确认登录身份，请重试")
            }
            if (cookie.isBlank()) secrets.removeSecret(FANQIE) else secrets.saveSecret(FANQIE, cookie)
            engine?.close()
            shelfRevision.value++
            engine = candidate
            return profile
        } catch (e: Exception) {
            candidate.close()
            throw e
        }
    }
    private val lock = Mutex()
    private val dir = File(context.cacheDir, "listening")

    suspend fun call(method: String, vararg fields: Pair<String, Any>): JSONObject {
        val current = checkNotNull(engine) { "当前安装包未包含听书组件" }
        return current.call(method, JSONObject(fields.toMap()))
    }

    override suspend fun lyrics(cookie: String, song: Song) =
        call("subtitle", "id" to song.albumId, "chapter" to song.id.substringAfter('-'),
            "tone" to (song.extra["tone"] ?: "0")).optString("lrc")

    override suspend fun playableStream(cookie: String, song: Song, workDir: File, quality: AudioQuality) =
        withContext(Dispatchers.IO) {
            val chapter = song.id.substringAfter('-')
            val tone = song.extra["tone"] ?: "0"
            require(song.isChapter && song.id == "${song.albumId}-$chapter" &&
                listOf(song.albumId, chapter, tone).all { it.length in 1..24 && it.all(Char::isDigit) })
            lock.withLock {
                dir.mkdirs()
                // 延迟取流可能赶上电视换账号，不能复用上一位用户的文件。
                val profile = song.extra["profile"] ?: "guest"
                if (profile != context.listening.account.value) throw IOException("听书账号已切换")
                val file = File(dir, "$profile-${song.id}-$tone.m4a")
                if (!file.isFile) {
                    val info = call("audio", "id" to song.albumId, "chapter" to chapter, "tone" to tone)
                    if (info.optBoolean("toneUnavailable")) throw ToneUnavailable()
                    if (info.optLong("size") > 128L * 1024 * 1024) throw IOException("本章音频过大")
                    val process = ProcessBuilder(component.absolutePath, "--out", file.absolutePath)
                        .redirectErrorStream(true).start()
                    try {
                        process.outputStream.bufferedWriter().use { it.write(info.toString()) }
                        val report = process.inputStream.bufferedReader().use { it.readText() }
                        if (process.waitFor() != 0 || !file.isFile || !JSONObject(report).optBoolean("ok")) {
                            throw IOException("本章音频准备失败，请重试")
                        }
                    } finally {
                        process.destroy()
                    }
                }
                val retriever = MediaMetadataRetriever()
                val duration = try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                } catch (_: RuntimeException) {
                    0L
                } finally {
                    retriever.release()
                }
                if (duration <= 0) {
                    file.delete()
                    throw IOException("无法读取本章音频")
                }
                file.setLastModified(System.currentTimeMillis())
                // 缓存只留近期章节，续听位置另存，清理缓存不影响历史。
                dir.listFiles()?.filter { it.extension == "m4a" }?.sortedByDescending { it.lastModified() }
                    ?.drop(12)?.forEach { if (it != file) it.delete() }
                PlayableStream(Uri.fromFile(file).toString(), "m4a", extra = mapOf("durationMs" to duration.toString()))
            }
        }
}
