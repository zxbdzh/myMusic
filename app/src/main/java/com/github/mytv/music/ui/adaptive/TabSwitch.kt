package com.github.mytv.music.ui.adaptive

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * 按住控件不动，再滑过 48dp 切到相邻标签页：[horizontal] 时右滑上一个、左滑下一个，竖着时下滑上一个、上滑下一个，到头停住。
 * 提前抬手或先滑走都不算，交给子项当普通点击。读屏另有「上一个 / 下一个标签页」自定义操作。
 */
@Composable
internal fun Modifier.holdSwitchTabs(horizontal: Boolean, onSwitch: (Int) -> Unit): Modifier {
    val haptic = LocalHapticFeedback.current
    val currentSwitch by rememberUpdatedState(onSwitch)
    return this
        .pointerInput(horizontal) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // 先按住不动：提前抬手或先滑走都不算，交给子项当普通点击
                val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                            ?: return@withTimeoutOrNull
                        if (!change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            return@withTimeoutOrNull
                        }
                    }
                }
                if (released != null) return@awaitEachGesture
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                var total = 0f
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    total += if (horizontal) change.position.x - change.previousPosition.x else change.position.y - change.previousPosition.y
                    change.consume()
                    if (abs(total) > 48.dp.toPx()) {
                        currentSwitch(if (total > 0) -1 else 1)
                        break
                    }
                }
            }
        }
        .semantics {
            customActions = listOf(
                CustomAccessibilityAction("上一个标签页") { currentSwitch(-1); true },
                CustomAccessibilityAction("下一个标签页") { currentSwitch(1); true },
            )
        }
}
