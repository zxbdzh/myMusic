package com.github.mytv.music

import com.github.mytv.music.data.share.SharePublishEvent
import com.github.mytv.music.data.share.SharePublishPhase
import com.github.mytv.music.data.share.SharePublishState
import com.github.mytv.music.data.share.newShareIdempotencyKey
import com.github.mytv.music.data.share.reduce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分享任务的状态机（docs/online-sharing/DESIGN.md 的「发布与幂等」「失败与重试」「退出语义」）：
 * 发布中不重复建分享、重试沿用同一个幂等键、撤销/过期后不能再操作、停止回到未发布。
 */
class SharePublishStateTest {

    private val key = "content-key-1"
    private val idle = SharePublishState(snapshotKey = key)

    private fun SharePublishState.start(snapshot: String = key, keyGen: String = "key-1") =
        reduce(SharePublishEvent.Start(snapshot)) { keyGen }

    /** 走到「上传中」的捷径：检查 → 准备 → 音频就绪。 */
    private fun SharePublishState.uploading(bytes: Long = 8_000_000L, quality: String = "标准 · 128 kbps · MP3") =
        start().reduce(SharePublishEvent.ReuseMissed)
            .reduce(SharePublishEvent.AudioReady(quality, bytes))

    @Test
    fun startChecksForReuseBeforeDownloading() {
        val state = idle.start()
        assertEquals(SharePublishPhase.Checking, state.phase)
        assertEquals(0f, state.progress, 0f)
        assertEquals("key-1", state.idempotencyKey)
        assertEquals(1, state.attempts)
        assertTrue(state.busy)
        assertTrue(state.transferable)
        assertFalse(state.canPublish)
    }

    @Test
    fun reuseMissThenAudioReadyMovesThroughPreparingToUploading() {
        val preparing = idle.start()
            .reduce(SharePublishEvent.ReuseMissed)
        assertEquals(SharePublishPhase.Preparing, preparing.phase)

        val uploading = preparing.reduce(SharePublishEvent.AudioReady("标准 · 128 kbps · MP3", 3_400_000L))
        assertEquals(SharePublishPhase.Uploading, uploading.phase)
        assertEquals("key-1", uploading.idempotencyKey)
        assertEquals("标准 · 128 kbps · MP3", uploading.actualQuality)
        // 上传的总字节以真实整曲文件为准
        assertEquals(3_400_000L, uploading.totalBytes)
    }

    @Test
    fun downloadProgressIsVisibleBeforeUploading() {
        val preparing = idle.start().reduce(SharePublishEvent.ReuseMissed)
        val half = preparing.reduce(SharePublishEvent.DownloadProgress(1_700_000L, 3_400_000L))
        assertEquals(SharePublishPhase.Preparing, half.phase)
        assertEquals(1_700_000L, half.preparedBytes)
        assertEquals(3_400_000L, half.totalBytes)
        assertEquals(0.5f, half.progress, 0.0001f)
        // 准备阶段不能说成「上传中」
        assertFalse(half.hasUploadPercent)
    }

    @Test
    fun startIsIgnoredWhilePublishingOrReady() {
        // 连点两次不能建出两个分享：键和阶段都不能变
        val uploading = idle.uploading()
        val again = uploading.start(keyGen = "key-2")
        assertEquals("key-1", again.idempotencyKey)
        assertEquals(SharePublishPhase.Uploading, again.phase)

        val processing = uploading.reduce(SharePublishEvent.ServerAccepted("share-1"))
        assertEquals("key-1", processing.start(keyGen = "key-3").idempotencyKey)

        val ready = processing.reduce(SharePublishEvent.Ready("share-1", "https://share.example/s/token"))
        assertEquals(ready, ready.start(keyGen = "key-4"))
    }

    @Test
    fun progressUsesRealBytesAndIsClamped() {
        val uploading = idle.uploading()
        val a = uploading.reduce(SharePublishEvent.Progress(4_000_000L, 8_000_000L))
        assertEquals(0.5f, a.progress, 0.0001f)
        assertEquals(4_000_000L, a.uploadedBytes)
        assertTrue(a.hasUploadPercent)

        // 超出总长按 100% 显示，不能出现 170%
        assertEquals(1f, a.reduce(SharePublishEvent.Progress(13_600_000L, 8_000_000L)).progress, 0.0001f)

        // 服务端接管后进度不再由客户端上报
        val processing = a.reduce(SharePublishEvent.ServerAccepted("share-1"))
        assertEquals(1f, processing.reduce(SharePublishEvent.Progress(1_000L, 8_000_000L)).progress, 0.0001f)
        assertFalse(processing.hasUploadPercent)
    }

    @Test
    fun serverAcceptanceCarriesTheShareId() {
        val state = idle.uploading()
            .reduce(SharePublishEvent.Progress(6_400_000L, 8_000_000L))
            .reduce(SharePublishEvent.ServerAccepted("share-1"))
        assertEquals(SharePublishPhase.Processing, state.phase)
        assertEquals(1f, state.progress, 0f)
        assertEquals("share-1", state.shareId)
        // 服务器接管后本机已经停不下来，只能退出页面
        assertTrue(state.busy)
        assertFalse(state.transferable)
    }

    @Test
    fun readyCarriesTheLink() {
        val state = idle.uploading()
            .reduce(SharePublishEvent.ServerAccepted("share-1"))
            .reduce(SharePublishEvent.Ready("share-1", "https://share.example/s/token"))
        assertEquals(SharePublishPhase.Ready, state.phase)
        assertEquals("https://share.example/s/token", state.url)
        assertEquals("share-1", state.shareId)
        assertTrue(state.canRevoke)
        assertFalse(state.canPublish)
    }

    @Test
    fun reuseHitCanCarryTheReadyLinkWhileChecking() {
        // 点准备先进入 Checking；命中服务端已有分享时直接从 Checking 落到 Ready
        val state = idle.start().reduce(SharePublishEvent.Ready("share-1", "https://share.example/s/reused"))
        assertEquals(SharePublishPhase.Ready, state.phase)
        assertEquals("https://share.example/s/reused", state.url)
    }

    @Test
    fun retryFromTheFailureScreenReusesTheSameKey() {
        // 分享页的「重试」走的是新的发布请求：失败态必须能重新开始，而且沿用同一个幂等键
        val failed = idle.start()
            .reduce(SharePublishEvent.ReuseMissed)
            .reduce(SharePublishEvent.Failed("网络中断"))
        val again = failed.start(keyGen = "key-2")
        assertEquals(SharePublishPhase.Checking, again.phase)
        assertEquals("key-1", again.idempotencyKey)
        assertEquals(2, again.attempts)
        assertEquals("", again.error)
    }

    @Test
    fun automaticServerRetryKeepsTheKeyInsteadOfCreatingASecondShare() {
        // 服务端处理失败时允许用同一幂等键重传；换新键会在服务端留下第二份分享
        val processing = idle.uploading().reduce(SharePublishEvent.ServerAccepted("share-1"))
        val retried = processing.reduce(SharePublishEvent.Restart)
        assertEquals(SharePublishPhase.Preparing, retried.phase)
        assertEquals("key-1", retried.idempotencyKey)
        assertEquals(2, retried.attempts)
    }

    @Test
    fun restartIsIgnoredOutsideProcessing() {
        val uploading = idle.uploading()
        assertEquals(uploading, uploading.reduce(SharePublishEvent.Restart))
    }

    @Test
    fun failureKeepsTheKeySoRetryDoesNotDuplicate() {
        val failed = idle.uploading()
            .reduce(SharePublishEvent.Progress(4_800_000L, 8_000_000L))
            .reduce(SharePublishEvent.Failed("网络中断"))
        assertEquals(SharePublishPhase.Failed, failed.phase)
        assertEquals("网络中断", failed.error)
        assertEquals("key-1", failed.idempotencyKey)

        val retried = failed.reduce(SharePublishEvent.Retry)
        assertEquals(SharePublishPhase.Checking, retried.phase)
        assertEquals("key-1", retried.idempotencyKey)
        assertEquals(2, retried.attempts)
        assertEquals(0f, retried.progress, 0f)
        assertEquals("", retried.error)
    }

    @Test
    fun cancelStopsTheTransferButKeepsTheIdempotencyKey() {
        // 用户点「停止」：回到未发布，不能留成失败（失败会自动重试、还会弹错），
        // 幂等键保留，继续时服务端不会多出一份 awaiting_upload
        val stopped = idle.uploading()
            .reduce(SharePublishEvent.Progress(3_200_000L, 8_000_000L))
            .reduce(SharePublishEvent.Cancel)
        assertEquals(SharePublishPhase.Idle, stopped.phase)
        assertEquals("key-1", stopped.idempotencyKey)
        assertEquals("", stopped.url)
        assertEquals(0L, stopped.uploadedBytes)
        assertEquals(0L, stopped.totalBytes)
        assertFalse(stopped.busy)
        assertTrue(stopped.canPublish)

        val resumed = stopped.start(keyGen = "key-2")
        assertEquals(SharePublishPhase.Checking, resumed.phase)
        assertEquals("key-1", resumed.idempotencyKey)
    }

    @Test
    fun cancelIsIgnoredWhenNothingIsRunning() {
        val ready = idle.uploading().reduce(SharePublishEvent.Ready("share-1", "https://share.example/s/x"))
        assertEquals(ready, ready.reduce(SharePublishEvent.Cancel))
    }

    @Test
    fun reuseCheckFailureLandsOnTheDraftContent() {
        // 还没 Start 就查复用失败：失败必须挂在这次内容上，界面才知道该重试哪一份
        val failed = idle.reduce(SharePublishEvent.Failed("检查已有分享失败", key))
        assertEquals(SharePublishPhase.Failed, failed.phase)
        assertEquals(key, failed.snapshotKey)
        assertTrue(failed.canPublish)
    }

    @Test
    fun revokeClearsTheLinkAndBlocksFurtherRevoke() {
        val revoked = idle.uploading()
            .reduce(SharePublishEvent.Ready("share-1", "https://share.example/s/token"))
            .reduce(SharePublishEvent.Revoke)
        assertEquals(SharePublishPhase.Revoked, revoked.phase)
        assertEquals("", revoked.url)
        assertFalse(revoked.canRevoke)
        // 撤销后还能重新生成一份分享，但必须是新的幂等键
        assertTrue(revoked.canPublish)
        assertEquals("", revoked.idempotencyKey)

        // 再撤一次不改变状态，也不报错
        assertEquals(revoked, revoked.reduce(SharePublishEvent.Revoke))
    }

    @Test
    fun expireClearsTheLink() {
        val expired = idle.uploading()
            .reduce(SharePublishEvent.Ready("share-1", "https://share.example/s/token"))
            .reduce(SharePublishEvent.Expire)
        assertEquals(SharePublishPhase.Expired, expired.phase)
        assertEquals("", expired.url)
        assertFalse(expired.canRevoke)
        assertEquals("", expired.idempotencyKey)
    }

    @Test
    fun startAfterRevokeCreatesANewShare() {
        // 撤销后重新发布是另一份分享，必须换新的幂等键
        val revoked = idle.uploading()
            .reduce(SharePublishEvent.Ready("share-1", "https://share.example/s/old"))
            .reduce(SharePublishEvent.Revoke)
        val republished = revoked.reduce(SharePublishEvent.Start(key)) { "key-2" }
        assertEquals(SharePublishPhase.Checking, republished.phase)
        assertEquals("key-2", republished.idempotencyKey)
        assertEquals("", republished.url)
    }

    @Test
    fun readyWithoutALinkIsIgnored() {
        // 没拿到链接就不能显示「可收听」，否则界面会给出一个空地址
        val checking = idle.start()
        assertEquals(checking, checking.reduce(SharePublishEvent.Ready("share-1", "")))
    }

    @Test
    fun restoredReuseSkipsUploading() {
        // 进入分享页时服务端已有同一份内容：直接可收听，不需要再传
        val restored = idle.reduce(
            SharePublishEvent.Restored(key, "share-1", "https://share.example/s/existing"),
        )
        assertEquals(SharePublishPhase.Ready, restored.phase)
        assertEquals("https://share.example/s/existing", restored.url)
        assertEquals("share-1", restored.shareId)
        assertEquals(0, restored.attempts)
    }

    @Test
    fun restoredIsIgnoredOncePublishingStarted() {
        val uploading = idle.uploading()
        assertEquals(
            uploading,
            uploading.reduce(SharePublishEvent.Restored(key, "share-x", "https://share.example/s/other")),
        )
    }

    @Test
    fun generatedKeyMatchesTheServiceContract() {
        // 服务端要求 ^[\w-]{8,128}$
        val key = newShareIdempotencyKey()
        assertTrue(key, Regex("^[\\w-]{8,128}$").matches(key))
        assertTrue(key != newShareIdempotencyKey())
    }
}
