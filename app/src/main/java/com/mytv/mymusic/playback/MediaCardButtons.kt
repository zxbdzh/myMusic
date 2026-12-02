package com.mytv.mymusic.playback

import android.os.Bundle
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val FAVORITE_ACTION_PREFIX = "mymusic.favorite:"
internal val mediaCardLyricsCommand by lazy { SessionCommand("mymusic.floating_lyrics", Bundle.EMPTY) }

// Media3 比较 SessionCommand 时忽略 extras，曲目标识放进 action 才会触发旧卡片按钮更新。
internal fun mediaCardFavoriteAction(mediaId: String?): String? =
    mediaId?.takeIf { it.isNotBlank() }?.let { FAVORITE_ACTION_PREFIX + it }

internal fun isMediaCardFavoriteAction(action: String): Boolean = action.startsWith(FAVORITE_ACTION_PREFIX)

internal fun mediaCardFavoriteCommand(mediaId: String?): SessionCommand? =
    mediaCardFavoriteAction(mediaId)?.let { SessionCommand(it, Bundle.EMPTY) }

internal suspend fun <T : Any> applyMediaCardFavorite(
    action: String,
    currentMediaId: String?,
    toggle: suspend (String) -> T?,
): Boolean {
    val requestedMediaId = action.removePrefix(FAVORITE_ACTION_PREFIX)
    if (!isMediaCardFavoriteAction(action) || requestedMediaId.isBlank() || requestedMediaId != currentMediaId) return false
    // 事务返回变更记录就代表成功，取消收藏后的“未收藏”同样是成功结果。
    return toggle(requestedMediaId) != null
}

internal fun mediaCardLyricsState(attached: Boolean, hasPermission: Boolean, television: Boolean): Boolean =
    attached && hasPermission && !television

internal suspend fun applyMediaCardLyricsCommand(
    sessionActive: Boolean,
    television: Boolean,
    toggle: suspend () -> Boolean,
): Boolean {
    if (!sessionActive || television) return false
    // 权限交给统一状态同步处理，避免提前返回漏掉失败回写。
    return toggle()
}

/** 与手动操作共用锁，并在锁内读取设置，不能将排队前的旧值重放。 */
internal suspend fun restoreFloatingLyrics(
    commandMutex: Mutex,
    readEnabled: suspend () -> Boolean,
    overlayAttached: StateFlow<Boolean>,
    canEnable: () -> Boolean,
    saveEnabled: suspend (Boolean) -> Unit,
    sync: (Boolean) -> Boolean,
) {
    commandMutex.withLock {
        if (!readEnabled()) {
            sync(false)
        } else if (!overlayAttached.value || !canEnable()) {
            applyMediaCardLyrics(true, overlayAttached, canEnable, saveEnabled, sync, restoring = true)
        }
    }
}

internal suspend fun applyMediaCardLyrics(
    value: Boolean,
    overlayAttached: StateFlow<Boolean>,
    canEnable: () -> Boolean,
    saveEnabled: suspend (Boolean) -> Unit,
    sync: (Boolean) -> Boolean,
    restoring: Boolean = false,
): Boolean {
    var startAccepted = false
    var applied = false
    try {
        if (value && !canEnable()) return false
        // 恢复的是已落盘设置，只在实际窗口状态不一致时回写。
        if (!restoring) saveEnabled(value)
        val accepted = sync(value)
        startAccepted = value && accepted
        applied = accepted &&
            withTimeoutOrNull(2_000) { overlayAttached.first { it == value } } == value &&
            overlayAttached.value == value && (!value || canEnable())
        return applied
    } finally {
        if (!applied) withContext(NonCancellable) {
            val enabled = overlayAttached.value && canEnable()
            // 先撤销已受理但未挂窗的启动，再落盘关闭，避免迟到的窗口脱离开关状态。
            if (value && !enabled && (startAccepted || restoring)) sync(false)
            saveEnabled(enabled)
        }
    }
}

internal data class MediaCardButtonSpec(
    val icon: Int,
    val label: String,
    val slot: Int,
)

// Media3 1.11.1 的系统布局与默认通知都消费按钮偏好；OVERFLOW 提供附加操作且不替换上一首/下一首。
internal fun mediaCardButtonSpecs(favorite: Boolean, floatingLyrics: Boolean): List<MediaCardButtonSpec> = listOf(
    MediaCardButtonSpec(
        icon = if (favorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED,
        label = if (favorite) "已收藏" else "收藏",
        slot = CommandButton.SLOT_OVERFLOW,
    ),
    MediaCardButtonSpec(
        icon = if (floatingLyrics) CommandButton.ICON_SUBTITLES else CommandButton.ICON_SUBTITLES_OFF,
        label = if (floatingLyrics) "关闭桌面歌词" else "桌面歌词",
        slot = CommandButton.SLOT_OVERFLOW,
    ),
)

internal fun mediaCardButtons(
    favoriteCommand: SessionCommand?,
    favorite: Boolean,
    floatingLyrics: Boolean,
): List<CommandButton> =
    mediaCardButtonSpecs(favorite, floatingLyrics).mapIndexedNotNull { index, spec ->
        val command = if (index == 0) favoriteCommand ?: return@mapIndexedNotNull null else mediaCardLyricsCommand
        // 使用 Media3 的语义图标，让只显示图标的系统界面也能区分状态。
        CommandButton.Builder(spec.icon)
            .setSessionCommand(command)
            .setDisplayName(spec.label)
            .setSlots(spec.slot)
            .build()
    }
