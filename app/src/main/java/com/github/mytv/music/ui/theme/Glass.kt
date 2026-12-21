package com.github.mytv.music.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

/** 可点的玻璃控件按下时的放大倍数；整块胶囊（里面有多个按钮）不传，保持 1f。 */
const val GlassPressedScale = 1.04f

/**
 * 给这个控件铺一层表面色。
 *
 * 玻璃材质已回退：不做模糊、高光和倾斜，直接用调用点给的 [fallback] 当底色。
 * 按下放大和 [alpha] 淡入淡出保留，动效不受影响。
 */
@Composable
fun Modifier.liquidGlass(
    shape: CornerBasedShape,
    fallback: Color = MaterialTheme.colorScheme.surfaceContainer,
    alpha: () -> Float = { 1f },
    pressedScale: Float = 1f,
    interactionSource: InteractionSource? = null,
): Modifier {
    val reduceMotion = LocalAppearance.current.reduceMotion
    // 只在有交互源时订阅按下状态；没有就不订阅，避免空悬一个永远不会触发的组合
    val pressed = if (interactionSource != null) interactionSource.collectIsPressedAsState().value else false
    val scale = if (!reduceMotion && pressed && pressedScale != 1f) pressedScale else 1f
    return this
        .background(fallback.copy(alpha = fallback.alpha * alpha()), shape)
        .then(if (scale != 1f) Modifier.scale(scale) else Modifier)
}

/** 玻璃容器；材质回退后没有融合，直接返回原修饰符。 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.glassContainer(mergeDistance: Dp): Modifier = this
