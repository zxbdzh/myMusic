package com.github.mytv.music.ui.player.share

import java.util.concurrent.atomic.AtomicBoolean

/**
 * 分享页外部动作（打开系统分享面板、写相册）的闸门：一次用户操作只允许一个动作落地。
 *
 * 为什么需要两道守卫：
 * - 互斥：动作还在跑时（抓图层、写文件）第二下必须挡掉，否则会存出两张图；
 * - 冷却：动作结束后 [leave] 立刻放开的话，系统面板是**异步**弹出来的，用户在半秒内
 *   再点一下（面板还没盖住按钮）就会再启动一个分享面板。所以结束之后留一小段冷却，
 *   这段时间的连点都算同一次操作。
 *
 * 动作结束（成功、失败、取消）都必须 [leave]，否则按钮会一直不可用；冷却走真实时钟，
 * 测试可以注入假时钟，不靠 sleep。
 */
internal class ShareActionGate(
    private val cooldownMs: Long = SHARE_ACTION_COOLDOWN_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val running = AtomicBoolean(false)

    /** 上一次动作结束的时间；[Long.MIN_VALUE] 表示还没跑过（第一次点击不受冷却限制）。 */
    @Volatile
    private var releasedAt = Long.MIN_VALUE

    /** 抢占一次动作；动作在跑或刚结束还在冷却里时返回 false，调用方直接忽略这次点击。 */
    fun tryEnter(): Boolean {
        val last = releasedAt
        // 时钟回拨（改系统时间）时算作已经过了冷却：宁可多开一次，也不能让按钮永久不可用
        val cooling = last != Long.MIN_VALUE && clock() - last in 0 until cooldownMs
        if (cooling) return false
        return running.compareAndSet(false, true)
    }

    /** 动作结束，开始冷却；冷却过后下一次点击照常可用。 */
    fun leave() {
        releasedAt = clock()
        running.set(false)
    }
}

/** 动作结束后的冷却：要盖住系统面板异步弹出、用户下意识再点一下的那段时间。 */
internal const val SHARE_ACTION_COOLDOWN_MS = 800L
