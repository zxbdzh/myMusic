package com.github.mytv.music.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Brush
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
 * 玻璃本身不染主题色，只透出下面内容的颜色。模糊不可用时退回静态玻璃（高光边加接近不透明的底色）。
 * 「高对比度」开启时玻璃加实线描边、底色更实，背后内容不再透出。
 */
enum class GlassVariant { Regular, Clear }

/** 可点的玻璃控件按下时的放大倍数；整块胶囊（里面有多个按钮）不传，保持 1f。 */
const val GlassPressedScale = 1.04f

/** 播放页自己的模糊来源（流光背景），给压在封面上的次要控件取背景。 */
val LocalPlayerHaze = staticCompositionLocalOf<HazeState?> { null }

/** Clear 压在亮底上要垫的暗化层：Apple 的 Clear 材质是 35% 黑。 */
private val ClearDim = Color.Black.copy(alpha = 0.35f)

/**
 * 给这个控件铺一层玻璃。
 *
 * [shape]、[alpha] 可以在动画里逐帧变：样式只建一次，变化在绘制阶段重新解析，不触发重组。
 * [pressedScale] 大于 1 时按下会让玻璃轻微放大；可点的控件传 [GlassPressedScale]，整块胶囊保持 1f。
 * [tintAlpha] 压住背后内容、托住上面的字：tint 铺在模糊之上、高光边之下，密度够时不用再往玻璃上盖实色。
 * [interactionSource] 给玻璃不在点击区自己这条链上的情况用（玻璃垫在两个点击区后面）。
 */
@Composable
fun Modifier.liquidGlass(
    shape: CornerBasedShape,
    variant: GlassVariant = GlassVariant.Regular,
    state: HazeState? = LocalHazeState.current,
    fallback: Color = MaterialTheme.colorScheme.surfaceContainer,
    alpha: () -> Float = { 1f },
    pressedScale: Float = 1f,
    tintAlpha: Float = 0f,
    interactionSource: InteractionSource? = null,
): Modifier {
    val policy = LocalBlurPolicy.current
    if (state == null || !policy.enabled) {
        // 没有模糊源或模糊不可用：静态玻璃，同一套色调加高光边和很轻的内明暗，底色接近不透明
        // shortcut: 静态玻璃（电视、关掉模糊、没有模糊源）没有按压放大和高光倾斜；需要时在静态分支里按 interactionSource 和倾斜补上。
        val a = alpha()
        val onSurface = MaterialTheme.colorScheme.onSurface
        val dark = onSurface.luminance() > 0.5f
        val clear = variant == GlassVariant.Clear
        // 高对比度：底色完全不透明，高光边换成实线描边，背后内容不再透出
        val highContrast = LocalAppearance.current.highContrast
        // 静态玻璃本来就不透，tintAlpha 只抬不降，免得没模糊的设备反倒更透
        val base = if (highContrast) fallback.copy(alpha = 1f) else if (clear) ClearDim else fallback.copy(alpha = fallback.alpha * maxOf(0.97f, tintAlpha))
        val sheen = if (clear) 0.06f else if (dark) 0.07f else 0.10f
        val shade = if (clear) 0f else if (dark) 0.12f else 0.04f
        val edgeTop = if (clear) 0.30f else if (dark) 0.26f else 0.60f
        val edgeBottom = if (clear) 0.35f else if (dark) 0.45f else 0.14f
        return this
            .background(base.copy(alpha = base.alpha * a), shape)
            .background(
                Brush.verticalGradient(
                    0f to Color.White.fade(sheen, a),
                    0.45f to Color.Transparent,
                    1f to Color.Black.fade(shade, a),
                ),
                shape,
            )
            .then(
                if (highContrast) Modifier.border(1.5.dp, onSurface.copy(alpha = 0.9f * a), shape)
                else Modifier.border(1.dp, Brush.verticalGradient(0f to Color.White.fade(edgeTop, a), 1f to Color.Black.fade(edgeBottom, a)), shape),
            )
    }
    val reduceMotion = LocalAppearance.current.reduceMotion
    val tilt = LocalGlassTilt.current
    val highContrast = LocalAppearance.current.highContrast
    val shapeState = rememberUpdatedState(shape)
    val alphaState = rememberUpdatedState(alpha)
    // 库的深浅色预设是 internal，降级底色也只读系统深浅色；播放页和它的面板固定深色主题，
    // 系统是浅色时白字会糊在浅色玻璃上，所以本地主题和系统不一致时在这里把玻璃掰回来
    val localDark = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    val onSurface = MaterialTheme.colorScheme.onSurface
    val systemDark = isSystemInDarkTheme()
    // 本地主题和系统不一致时底色要够实才托得住字：库的 tint 和降级底色都只读系统深浅色
    val mismatchTint = 0.75f
    val style = remember(variant, pressedScale, reduceMotion, highContrast, localDark, systemDark, fallback, tintAlpha) {
        val base = when (variant) {
            GlassVariant.Regular -> GlassStyle.regular.then {
                if (localDark != systemDark) {
                    // 有模糊时 tint 垫在模糊上面；没有模糊时 fallbackColor 才是底色
                    tint(fallback.copy(alpha = mismatchTint))
                    fallbackColor(fallback.copy(alpha = mismatchTint))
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
                if (highContrast) {
                    // 高对比度：底色垫到接近不透明，再加一圈实线描边
                    tint(fallback.copy(alpha = 0.92f))
                    fallbackColor(fallback.copy(alpha = 0.92f))
                    edgeOutline(onSurface.copy(alpha = 0.9f), 1.5.dp)
                }
            }
            GlassVariant.Clear -> GlassStyle.clear.then {
                if (highContrast) {
                    tint(fallback.copy(alpha = 0.92f))
                    fallbackColor(fallback.copy(alpha = 0.92f))
                    edgeOutline(onSurface.copy(alpha = 0.9f), 1.5.dp)
                } else {
                    tint(ClearDim)
                }
            }
        }.then {
            // 带字的玻璃加密度：tint 在模糊之上、高光边之下，比另盖一层实色干净
            if (tintAlpha > 0f && !highContrast) tint(fallback.copy(alpha = tintAlpha.coerceIn(0f, 1f)))
            when (val current = shapeState.value) {
                is ContinuousRoundedCornerShape -> shape(current)
                is RoundedCornerShape -> shape(current)
                else -> {}
            }
            alpha(alphaState.value())
            // 高光跟着设备倾斜走；样式块在绘制阶段解析，读 State 不触发重组
            lightPosition(BiasAlignment(tilt.value.x, tilt.value.y))
        }
        if (reduceMotion || pressedScale == 1f) base else base.then { pressed { scale(pressedScale) } }
    }
    val input = HazeInput.Sources(state)
    // shortcut: 玻璃着色器的模糊在 MuMu 上实测是空的（只画出边缘），真机未验证；Regular 先垫一层经典模糊兜底。
    // 真机若也这样糊，说明着色器路径本身有问题，再撤这层查。
    val under = if (variant == GlassVariant.Regular) {
        this.clip(shape).hazeBlur(input, style = HazeMaterials.regular(fallback.copy(alpha = if (highContrast) 0.92f else 0.6f)).then { blurEnabled(true); alpha(alphaState.value()) })
    } else {
        this
    }
    return under.hazeGlass(
        input = input,
        style = style,
        interactionSource = interactionSource,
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

/** 静态玻璃的渐变端点色：强度乘 [a]，玻璃淡入淡出时高光边跟着一起淡。 */
private fun Color.fade(strength: Float, a: Float): Color = copy(alpha = alpha * strength * a)
