package com.github.mytv.music.data.share

import java.io.File

/**
 * 分享用的整曲文件。[owned] 是这次发布自己下载的临时文件（结束时删掉）；
 * false 表示直接复用用户自己的下载，任何路径都不能删它。
 */
internal data class PreparedShareAudio(val file: File, val qualityLabel: String, val owned: Boolean = true)

/**
 * 一次发布内的音频准备槽：只在第一次真正准备。
 *
 * 服务端处理失败后的自动重试、以及同一份内容的再次尝试，都直接复用同一个文件，
 * 不再重新下载整曲——#638 里「一次操作像触发了两次」的一条真实路径正是这种重下 + 重传。
 * 发布结束（成功、失败、停止）由 [release] 清掉自己下的临时文件；复用的用户文件不动。
 */
internal class SharePreparedAudioSlot {
    var prepared: PreparedShareAudio? = null
        private set

    /** 已经准备好就直接给，否则准备一次并记住。 */
    suspend fun obtain(prepare: suspend () -> PreparedShareAudio): PreparedShareAudio =
        prepared ?: prepare().also { prepared = it }

    /** 发布结束：删掉自己下的临时文件，允许下一次重新准备。 */
    fun release() {
        prepared?.takeIf { it.owned }?.file?.delete()
        prepared = null
    }
}
