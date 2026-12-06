package com.github.mytv.music

import com.github.mytv.music.data.Song
import com.github.mytv.music.data.ShareCardStyle
import com.github.mytv.music.data.native.AudioQuality
import com.github.mytv.music.data.share.ShareClipRange
import com.github.mytv.music.data.share.ShareDefaultView
import com.github.mytv.music.data.share.ShareLyricSource
import com.github.mytv.music.data.share.ShareLyricWord
import com.github.mytv.music.data.share.ShareMode
import com.github.mytv.music.data.share.ShareQuality
import com.github.mytv.music.data.share.buildShareMetadata
import com.github.mytv.music.data.share.contentKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分享快照的规则（docs/online-sharing/DESIGN.md 的「与分享服务的契约」）：
 * 整曲模式不能带片段字段、选句下标必须落在歌词范围内、模板名与音质映射固定。
 */
class ShareMetadataTest {

    private val song = Song(
        id = "2150000001",
        name = "Blue Hour",
        artist = "A. Example",
        source = "netease",
        duration = 228,
        link = "https://music.163.com/song?id=2150000001",
    )

    private val lines = listOf(
        ShareLyricSource(text = "第一句", atMs = 10_000),
        ShareLyricSource(text = "第二句", atMs = 30_000, translation = "second"),
        ShareLyricSource(text = "第三句", atMs = 60_000),
    )

    @Test
    fun fullModeCarriesNoClipFields() {
        val metadata = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        )
        assertEquals(ShareMode.Full, metadata.mode)
        assertNull(metadata.clipStartMs)
        assertNull(metadata.clipEndMs)
    }

    @Test
    fun clipModeCarriesTheConfirmedRange() {
        val metadata = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0, 1),
            durationMs = 228_000,
            mode = ShareMode.Clip,
            clip = ShareClipRange(startMs = 9_000, endMs = 61_000),
        )
        assertEquals(9_000L, metadata.clipStartMs)
        assertEquals(61_000L, metadata.clipEndMs)
    }

    @Test
    fun clipModeWithoutRangeIsRejected() {
        // 片段模式没有范围就发出去，服务端会判 invalid_metadata；在本地就要拦住
        assertThrows(IllegalArgumentException::class.java) {
            buildShareMetadata(
                song = song,
                style = ShareCardStyle.Rushed,
                quality = AudioQuality.High,
                lines = lines,
                selectedIndexes = setOf(0),
                durationMs = 228_000,
                mode = ShareMode.Clip,
                clip = null,
            )
        }
    }

    @Test
    fun lyricEndUsesNextLineStartAndSongEnd() {
        val metadata = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        )
        assertEquals(listOf(30_000L, 60_000L, 228_000L), metadata.lyrics.map { it.endMs })
        assertEquals("第二句", metadata.lyrics[1].text)
        assertEquals("second", metadata.lyrics[1].translation)
        // 没有翻译的句子不能带空串过去（服务端会当成多一格）
        assertNull(metadata.lyrics[0].translation)
    }

    @Test
    fun timestampsBeyondSongDurationAreClampedIntoTheValidRange() {
        // 个别来源的行时间会超过歌曲长度；服务端要求 atMs < endMs ≤ durationMs，本地先夹住
        val metadata = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = listOf(ShareLyricSource(text = "late", atMs = 300_000)),
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        )
        assertEquals(227_999L, metadata.lyrics[0].atMs)
        assertEquals(228_000L, metadata.lyrics[0].endMs)
    }

    @Test
    fun selectedIndexesAreSortedAndOutOfRangeRejected() {
        val metadata = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(2, 0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        )
        assertEquals(listOf(0, 2), metadata.selectedLineIndexes)

        assertThrows(IllegalArgumentException::class.java) {
            buildShareMetadata(
                song = song,
                style = ShareCardStyle.Rushed,
                quality = AudioQuality.High,
                lines = lines,
                selectedIndexes = setOf(3),
                durationMs = 228_000,
                mode = ShareMode.Full,
            )
        }
    }

    @Test
    fun templateNamesFollowCardStyles() {
        fun templateOf(style: ShareCardStyle) = buildShareMetadata(
            song = song,
            style = style,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        ).template

        assertEquals("player", templateOf(ShareCardStyle.Player))
        assertEquals("album-art", templateOf(ShareCardStyle.AlbumArt))
        assertEquals("spotify", templateOf(ShareCardStyle.Spotify))
        assertEquals("brat", templateOf(ShareCardStyle.Brat))
        // 参考 oh my go 的五款复用服务端白名单里的旧桌面模板名
        assertEquals("minimal", templateOf(ShareCardStyle.Minimal))
        assertEquals("cinema", templateOf(ShareCardStyle.Cinema))
        assertEquals("vinyl", templateOf(ShareCardStyle.Vinyl))
        assertEquals("polaroid", templateOf(ShareCardStyle.Polaroid))
        assertEquals("ticket", templateOf(ShareCardStyle.Ticket))
    }

    @Test
    fun qualityFallsIntoThreeTiers() {
        fun qualityOf(quality: AudioQuality) = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = quality,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        ).quality

        assertEquals(ShareQuality.Lossless, qualityOf(AudioQuality.Lossless))
        assertEquals(ShareQuality.Lossless, qualityOf(AudioQuality.HiRes))
        assertEquals(ShareQuality.High, qualityOf(AudioQuality.Ultra))
        assertEquals(ShareQuality.Standard, qualityOf(AudioQuality.Auto))
    }

    @Test
    fun songIdentityComesFromTheSongItself() {
        val metadata = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        )
        assertEquals("Blue Hour", metadata.title)
        assertEquals("A. Example", metadata.artists)
        assertEquals("netease", metadata.sourceId)
        assertEquals("2150000001", metadata.trackId)
        assertEquals(228_000L, metadata.durationMs)
        assertEquals("https://music.163.com/song?id=2150000001", metadata.sourceUrl)
    }

    @Test
    fun wordTimingsAreClampedToTheLineAndDriveStageEnd() {
        // 逐字时间越界会让服务端拒绝整条快照；本地先夹进这一句的显示区间
        val timed = listOf(
            ShareLyricSource(
                text = "第一句",
                atMs = 10_000,
                words = listOf(
                    ShareLyricWord("first", 9_000, 11_500),
                    ShareLyricWord("second", 11_600, 40_000),
                ),
            ),
            ShareLyricSource(text = "第二句", atMs = 30_000),
        )
        val metadata = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = timed,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        )
        val words = metadata.lyrics[0].words.orEmpty()
        assertEquals(10_000L, words[0].startMs)
        assertEquals(11_500L, words[0].endMs)
        assertEquals(30_000L, words[1].endMs)
        assertEquals(30_000L, metadata.lyrics[0].stageEndMs)
        assertNull(metadata.lyrics[1].words)
    }

    @Test
    fun defaultViewFollowsTheSnapshot() {
        val stage = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
            defaultView = ShareDefaultView.Stage,
        )
        assertEquals("stage", stage.defaultView)
        val lyrics = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        )
        assertNull(lyrics.defaultView)
    }

    @Test
    fun contentKeyIsSafeWhenTheSongHasNoDuration() {
        // 直播/时长未知时分享页仍会组合；身份键不能因为快照不合法把界面崩掉
        val draft = com.github.mytv.music.data.share.SharePublishDraft(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 0,
            mode = ShareMode.Full,
        )
        val key = draft.contentKey()
        assertTrue(key.isNotBlank())
        assertEquals(key, draft.contentKey())
        assertTrue(key != draft.copy(selectedIndexes = setOf(0, 1)).contentKey())
    }

    @Test
    fun contentKeyTracksTheVisibleSnapshotButNotTheCover() {
        // 封面是异步取的，不能让封面哈希把「正在发布的任务」和界面上的内容拆成两份
        val base = buildShareMetadata(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        )
        assertEquals(base.contentKey(), base.copy(coverHash = "a".repeat(64)).contentKey())

        // 选句、默认页、模板任一变化都是另一份内容，不能复用旧链接
        assertTrue(
            base.contentKey() != base.copy(selectedLineIndexes = listOf(0, 1)).contentKey(),
        )
        assertTrue(
            base.contentKey() != base.copy(defaultView = "stage").contentKey(),
        )
        assertTrue(
            base.contentKey() != base.copy(template = "spotify").contentKey(),
        )
        // origin 只进本地身份键：两台自建服务上同一份快照不能互相顶掉状态
        assertTrue(base.contentKey() != base.contentKey("https://a.example"))
        assertTrue(base.contentKey("https://a.example") != base.contentKey("https://b.example"))
        assertEquals(base.contentKey("https://a.example"), base.copy(coverHash = "b".repeat(64)).contentKey("https://a.example"))
    }

    @Test
    fun draftIdentityIncludesTheServerOrigin() {
        val draft = com.github.mytv.music.data.share.SharePublishDraft(
            song = song,
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.Standard,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
            serverUrl = "https://a.example",
        )
        val onB = draft.copy(serverUrl = "https://b.example")
        assertTrue(draft.contentKey() != onB.contentKey())
        // 地址写法不同但规范化后是同一台服务：仍算同一份内容
        assertEquals(draft.contentKey(), draft.copy(serverUrl = "https://a.example/").contentKey())
        // 改卡片样式会变成另一份服务端快照（服务端复用按完整 metadata 哈希）
        assertTrue(draft.contentKey() != draft.copy(style = ShareCardStyle.Spotify).contentKey())
    }

    @Test
    fun blankSourceUrlIsOmitted() {
        // 空串会被服务端当成非法 URL（400），无链接的本地歌必须不带这个字段
        fun urlOf(link: String): String? = buildShareMetadata(
            song = song.copy(link = link),
            style = ShareCardStyle.Rushed,
            quality = AudioQuality.High,
            lines = lines,
            selectedIndexes = setOf(0),
            durationMs = 228_000,
            mode = ShareMode.Full,
        ).sourceUrl

        assertNull(urlOf(""))
        // 服务端拒绝带 userinfo / @ 或非 http(s) 的地址；宁可不发原曲链接也不能整条分享失败
        assertNull(urlOf("file:///sdcard/a.mp3"))
        assertNull(urlOf("https://user@example.com/song/1"))
        assertNull(urlOf("https://example.com/@someone/song"))
        assertEquals("https://example.com/song/1", urlOf("https://example.com/song/1"))
    }
}
