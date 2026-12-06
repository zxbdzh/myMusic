package com.github.mytv.music

import com.github.mytv.music.data.DOWNLOAD_DONE
import com.github.mytv.music.data.DOWNLOAD_FAILED
import com.github.mytv.music.data.DownloadRecord
import com.github.mytv.music.data.share.SHARE_AUDIO_MAX_KBPS
import com.github.mytv.music.data.share.reusableShareAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * 分享复用已下载整曲的判定：#638 的慢主要来自「分享前先把整曲下载一遍再上传」，
 * 已经下载好的同一首歌不该再下一遍；但本地文件比分享档大（320k / 无损）时复用它只会更慢，
 * 所以要按码率挡住。
 */
class ShareDownloadedAudioTest {

    private val key = "netease:1"
    private val path = "F:/tmp/share-download-test.mp3"

    private fun record(state: String = DOWNLOAD_DONE, recordPath: String = path, key: String = this.key) =
        DownloadRecord(key = key, payload = "{}", path = recordPath, state = state, updatedAt = 0L)

    private fun exists(@Suppress("UNUSED_PARAMETER") any: String) = true

    @Test
    fun `finished download within the share tier is reused`() {
        listOf(64, 96, 128, 160).forEach { bitrate ->
            assertEquals(File(path), reusableShareAudio(key, record(), bitrate, SHARE_AUDIO_MAX_KBPS, ::exists))
        }
    }

    @Test
    fun `bigger or unknown local files are not reused`() {
        // 320k、无损（码率记 0 或很高的）复用只会让上传更慢
        listOf(192, 320, 1000, 0, -1).forEach { bitrate ->
            assertNull(reusableShareAudio(key, record(), bitrate, SHARE_AUDIO_MAX_KBPS, ::exists))
        }
    }

    @Test
    fun `only finished downloads of the same song count`() {
        assertNull(reusableShareAudio(key, null, 128, SHARE_AUDIO_MAX_KBPS, ::exists))
        assertNull(reusableShareAudio(key, record(state = DOWNLOAD_FAILED), 128, SHARE_AUDIO_MAX_KBPS, ::exists))
        assertNull(reusableShareAudio("other:2", record(), 128, SHARE_AUDIO_MAX_KBPS, ::exists))
        // 文件被清掉（缓存清理、用户删歌）时不能拿一条空路径去上传
        assertNull(reusableShareAudio(key, record(), 128, SHARE_AUDIO_MAX_KBPS) { false })
    }
}
