package com.mytv.mymusic.data.share

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WeChatShareTest {

    // ---------- 标题 / 描述 ----------

    @Test
    fun `标题拼接歌名和歌手`() {
        assertEquals("晴天 - 周杰伦", weChatCardTitle("晴天", "周杰伦"))
        assertEquals("晴天", weChatCardTitle("晴天", ""))
        assertEquals("周杰伦", weChatCardTitle("", "周杰伦"))
        assertEquals("myMusic 分享", weChatCardTitle("", ""))
    }

    @Test
    fun `标题按 UTF-8 字节截断且不切坏中文`() {
        val title = "歌".repeat(200) // 600 字节，超过 512
        val truncated = weChatCardTitle(title, "")
        val bytes = truncated.toByteArray(Charsets.UTF_8)
        assertTrue(bytes.size <= WECHAT_TITLE_MAX_BYTES)
        assertTrue(truncated.endsWith("…"))
        // 合法 UTF-8：重新编码后内容不变
        assertEquals(truncated, String(bytes, Charsets.UTF_8))
    }

    @Test
    fun `描述不超过 1KB`() {
        val description = weChatCardDescription("歌手".repeat(400))
        assertTrue(description.toByteArray(Charsets.UTF_8).size <= WECHAT_DESC_MAX_BYTES)
    }

    @Test
    fun `按码点截断不会切坏表情`() {
        val text = "😀".repeat(100) // 每个 4 字节
        val truncated = truncateUtf8(text, 32)
        assertTrue(truncated.toByteArray(Charsets.UTF_8).size <= 32)
        assertTrue(truncated.endsWith("…"))
        assertEquals(truncated, String(truncated.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
    }

    // ---------- 入口可见性 ----------

    @Test
    fun `电视、缺 AppID、未装微信都不显示入口`() {
        assertTrue(weChatEntryVisible(isTv = false, configured = true, installed = true))
        assertTrue(!weChatEntryVisible(isTv = true, configured = true, installed = true))
        assertTrue(!weChatEntryVisible(isTv = false, configured = false, installed = true))
        assertTrue(!weChatEntryVisible(isTv = false, configured = true, installed = false))
        assertTrue(!weChatEntryVisible(isTv = false, configured = false, installed = false))
    }

    // ---------- 链接 ----------

    @Test
    fun `只接受 http 和 https`() {
        assertEquals("https://y.qq.com/n/ryqq/songDetail/1", weChatUrlOrNull("https://y.qq.com/n/ryqq/songDetail/1"))
        assertEquals("http://example.com/a", weChatUrlOrNull("http://example.com/a"))
        assertNull(weChatUrlOrNull("ftp://example.com/a"))
        assertNull(weChatUrlOrNull("javascript:alert(1)"))
        assertNull(weChatUrlOrNull("example.com/a"))
        assertNull(weChatUrlOrNull(""))
    }

    @Test
    fun `拒绝账号信息与本机回环地址`() {
        assertNull(weChatUrlOrNull("https://user:pw@example.com/a"))
        assertNull(weChatUrlOrNull("https://localhost/a"))
        assertNull(weChatUrlOrNull("http://127.0.0.1:8080/a"))
        assertNull(weChatUrlOrNull("http://[::1]/a"))
    }

    @Test
    fun `在线目标只接受在线链接`() {
        assertNull(weChatCardLink("https://song.example/1", null, onlineOnly = true))
        assertEquals(
            "https://share.example/s/1",
            weChatCardLink("https://song.example/1", "https://share.example/s/1", onlineOnly = true),
        )
    }

    @Test
    fun `默认优先原曲链接并回退在线链接`() {
        assertEquals(
            "https://song.example/1",
            weChatCardLink("https://song.example/1", "https://share.example/s/1", onlineOnly = false),
        )
        assertEquals(
            "https://share.example/s/1",
            weChatCardLink("", "https://share.example/s/1", onlineOnly = false),
        )
        assertNull(weChatCardLink("", null, onlineOnly = false))
    }

    // ---------- 缩略图 ----------

    @Test
    fun `缩略图不超过 32KB 且是正方形`() {
        val source = noiseBitmap(1200, 800)
        val bytes = weChatThumbnail(source)
        assertNotNull(bytes)
        assertTrue(bytes!!.size <= WECHAT_THUMB_MAX_BYTES)
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(decoded.width, decoded.height)
        // 调用方的原图不能因为压缩被回收
        assertEquals(1200, source.width)
    }

    @Test
    fun `正方形原图不会被压缩回收`() {
        val source = noiseBitmap(256, 256)
        val bytes = weChatThumbnail(source)
        assertNotNull(bytes)
        assertTrue(!source.isRecycled)
    }

    @Test
    fun `没有封面时应用图标兜底也能压到 32KB`() {
        // 用户要求缺封面用默认图：这里验证默认图确实取得到且不超微信上限
        val bytes = appIconThumbnail(org.robolectric.RuntimeEnvironment.getApplication())
        assertNotNull(bytes)
        assertTrue(bytes!!.size <= WECHAT_THUMB_MAX_BYTES)
    }

    private fun noiseBitmap(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val random = java.util.Random(7)
        // 每个色块都不同，避免纯色 JPEG 太小掩盖超限问题
        for (x in 0 until width step 16) {
            for (y in 0 until height step 16) {
                val paint = Paint().apply { color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }
                canvas.drawRect(x.toFloat(), y.toFloat(), (x + 16).toFloat(), (y + 16).toFloat(), paint)
            }
        }
        return bitmap
    }
}
