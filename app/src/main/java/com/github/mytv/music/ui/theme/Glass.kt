package com.github.mytv.music.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import dev.chrisbanes.haze.glass.GlassMemberTransition
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.hazeGlassContainer

/**
 * 功能层玻璃：导航、迷你播放器、播放页的次要控件。
 * 规则跟 Apple 的一致：只做功能层不进内容层；Regular 用在文字多的地方，Clear 只压在照片上并垫一层暗化；
 * 玻璃本身不染主题色，只透出下面内容的颜色。模糊关闭时退回不透明底色。
 */
enum class GlassVariant { Regular, Clear }

/** 播放页自己的模糊来源（流光背景），给压在封面上的次要控件取背景。 */
val LocalPlayerHaze = staticCompositionLocalOf<HazeState?> { null }

/** Clear 压在亮底上要垫的暗化层：Apple 的 Clear 材质是 35% 黑。 */
private val ClearDim = Color.Black.copy(alpha = 0.35f)

/**
 * 给这个控件铺一层玻璃。
 *
 * [shape]、[alpha] 可以在动画里逐帧变：样式只建一次，变化在绘制阶段重新解析，不触发重组。
 * [pressedScale] 大于 1 时按下会让玻璃轻微放大；整块胶囊不该跟着单个按钮动的地方传 1f。
 */
@Composable
fun Modifier.liquidGlass(
    shape: CornerBasedShape,
    variant: GlassVariant = GlassVariant.Regular,
    state: HazeState? = LocalHazeState.current,
    fallback: Color = MaterialTheme.colorScheme.surfaceContainer,
    alpha: () -> Float = { 1f },
    pressedScale: Float = 1f,
): Modifier {
    val policy = LocalBlurPolicy.current
    if (state == null || !policy.enabled) {
        // 没有模糊时底色自己也要跟着淡
        return this.background(fallback.copy(alpha = fallback.alpha * alpha()), shape)
    }
    val reduceMotion = LocalAppearance.current.reduceMotion
    val shapeState = rememberUpdatedState(shape)
    val alphaState = rememberUpdatedState(alpha)
    // 库的深浅色预设是 internal，降级底色也只读系统深浅色；播放页和它的面板固定深色主题，
    // 系统是浅色时白字会糊在浅色玻璃上，所以本地主题和系统不一致时在这里把玻璃掰回来
    val localDark = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    val systemDark = isSystemInDarkTheme()
    // 本地主题和系统不一致时底色要够实才托得住字：库的 tint 和降级底色都只读系统深浅色
    val tintAlpha = 0.75f
    val style = remember(variant, pressedScale, reduceMotion, localDark, systemDark, fallback) {
        val base = when (variant) {
            GlassVariant.Regular -> GlassStyle.regular.then {
                if (localDark != systemDark) {
                    // 有模糊时 tint 垫在模糊上面；没有模糊时 fallbackColor 才是底色
                    tint(fallback.copy(alpha = tintAlpha))
                    fallbackColor(fallback.copy(alpha = tintAlpha))
                }
                if (localDark) {
                    // 按库自己的 regularDark 抄的
                    specularIntensity(0.38f)
                    edgeShadow(Color.Black.copy(alpha = 0.32f))
                    ambientResponse(0.08f)
                    contrast(-0.31f)
                    whitePoint(-0.23f)
                    chromaMultiplier(1.25f)
                    edgeOutline(Color.Black.copy(alpha = 0.6f), 0.7.dp, topAndBottomStrength = 0.1f)
                    rimHighlight(0.25f, 1.dp, 0f)
                }
            }
            GlassVariant.Clear -> GlassStyle.clear.then { tint(ClearDim) }
        }.then {
            when (val current = shapeState.value) {
                is ContinuousRoundedCornerShape -> shape(current)
                is RoundedCornerShape -> shape(current)
                else -> {}
            }
            alpha(alphaState.value())
        }
        if (reduceMotion || pressedScale == 1f) base else base.then { pressed { scale(pressedScale) } }
    }
    val input = HazeInput.Sources(state)
    // shortcut: 玻璃着色器的模糊在 MuMu 上实测是空的（只画出边缘），真机未验证；Regular 先垫一层经典模糊兜底。
    // 真机若也这样糊，说明着色器路径本身有问题，再撤这层查。
    val under = if (variant == GlassVariant.Regular) {
        this.clip(shape).hazeBlur(input, style = HazeMaterials.regular(fallback.copy(alpha = 0.6f)).then { blurEnabled(true); alpha(alphaState.value()) })
    } else {
        this
    }
    return under.hazeGlass(
        input = input,
        style = style,
        memberTransition = if (reduceMotion) GlassMemberTransition.None else GlassMemberTransition.MatchedGeometry,
    )
}

/**
 * 玻璃容器：里面的玻璃成员靠得比 [mergeDistance] 近就融合成一块。
 * 静止时两块相距 8dp 各自成块，收起时间距归零才连起来——只有动画中靠近才融合。
 */
@Composable
fun Modifier.glassContainer(mergeDistance: Dp): Modifier =
    if (LocalBlurPolicy.current.enabled) this.hazeGlassContainer(mergeDistance) else this
