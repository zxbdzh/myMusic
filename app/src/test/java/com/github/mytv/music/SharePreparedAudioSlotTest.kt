package com.github.mytv.music

import com.github.mytv.music.data.share.PreparedShareAudio
import com.github.mytv.music.data.share.SharePreparedAudioSlot
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回归：#638 的一次操作「像触发了两次」。服务端处理失败后的自动重试原来会重新下载整曲再重传，
 * 这里锁住「同一次发布只准备一次音频」，以及结束时的清理只删自己下的临时文件、不动用户下载。
 */
class SharePreparedAudioSlotTest {

    private fun tempFile(name: String): File = File.createTempFile(name, ".mp3").apply {
        writeText("audio")
        deleteOnExit()
    }

    @Test
    fun `retry reuses the prepared file instead of preparing again`() = runBlocking<Unit> {
        val slot = SharePreparedAudioSlot()
        val file = tempFile("share-retry")
        var preparedTimes = 0
        val prepare: suspend () -> PreparedShareAudio = {
            preparedTimes++
            PreparedShareAudio(file, "标准 · 128 kbps")
        }

        val first = slot.obtain(prepare)
        val second = slot.obtain(prepare)

        assertEquals(1, preparedTimes)
        assertTrue(first === second)
        slot.release()
    }

    @Test
    fun `release deletes only the temporary file it downloaded`() = runBlocking<Unit> {
        val owned = tempFile("share-own")
        val userFile = tempFile("share-user")

        val slot = SharePreparedAudioSlot()
        slot.obtain { PreparedShareAudio(owned, "标准") }
        slot.release()
        assertFalse(owned.exists())
        assertNull(slot.prepared)

        // 复用用户下载的那份：结束也不能删
        slot.obtain { PreparedShareAudio(userFile, "复用已下载文件", owned = false) }
        slot.release()
        assertTrue(userFile.exists())
        userFile.delete()
    }

    @Test
    fun `a finished run prepares again next time`() = runBlocking<Unit> {
        val slot = SharePreparedAudioSlot()
        val file = tempFile("share-again")
        var preparedTimes = 0
        repeat(2) {
            slot.obtain {
                preparedTimes++
                PreparedShareAudio(file, "标准", owned = false)
            }
            slot.release()
        }
        assertEquals(2, preparedTimes)
        file.delete()
    }
}
