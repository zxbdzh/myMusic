package com.github.mytv.music.ui.adaptive

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import com.github.mytv.music.data.MiniPlayerTarget
import com.github.mytv.music.listening.isChapter
import com.github.mytv.music.ui.Cover
import com.github.mytv.music.ui.MusicActions
import com.github.mytv.music.ui.MusicUiState
import com.github.mytv.music.ui.TopTab
import com.github.mytv.music.ui.openLabel
import com.github.mytv.music.ui.visibleTabs
import com.github.mytv.music.ui.components.LocalSelectionChrome
import com.github.mytv.music.ui.components.PlayButtonSize
import com.github.mytv.music.ui.components.PlayPauseButton
import com.github.mytv.music.ui.components.SelectionActionDock
import com.github.mytv.music.ui.components.rememberSettlingOffsetState
import com.github.mytv.music.ui.components.sharedNowPlayingCover
import com.github.mytv.music.ui.components.sharedNowPlayingSheet
import com.github.mytv.music.ui.theme.LocalAppearance
import com.github.mytv.music.ui.theme.glassContainer
import com.github.mytv.music.ui.theme.liquidGlass
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

private val NavBarHeight = 64.dp
private val MiniHeight = 64.dp
private val MiniGap = 8.dp
/** 悬浮胶囊离屏幕左右边和系统导航栏上沿的距离。 */
private val FloatingMargin = 16.dp
private val FloatingBottom = 12.dp
/** 紧凑胶囊的高度：迷你播放器只留封面和播放键，导航只留图标。 */
private val CompactHeight = 56.dp
private val CompactMiniWidth = 102.dp
private val CompactItemWidth = 48.dp
/** 两块玻璃相距小于这个值才开始融合；静止时相距 [MiniGap]，各自成块。 */
private val MergeDistance = 6.dp

/** 导航条一项的宽：4 项加左右各 8dp ≈ 304dp，5 项 376dp；屏幕放不下时按可用宽度收窄。 */
private val PillItemWidth = 72.dp
private val PillPadding = 8.dp

/**
 * 浮层总高度（不含系统导航栏），列表底部要让出这么多。
 * 有歌在播时是迷你播放器 + 导航条；没歌在播时只有导航条。
 */
fun phoneOverlayHeight(hasMini: Boolean): Dp =
    FloatingBottom * 2 + NavBarHeight + if (hasMini) MiniHeight + MiniGap else 0.dp

/**
 * 手机底部：悬浮的玻璃胶囊。
 * 有歌时上面是迷你播放器、下面是导航条，两块玻璃相距 8dp 各自成块；列表往下滚时收成一行紧凑胶囊，
 * 两块靠到 0 才融合成一块。多选时迷你播放器的槽位换成多选菜单，导航条照旧。
 *
 * [fraction] 的 0..1 由 [compact] 推出来；展开是上下排、紧凑是左右排，两种排法之间每个成员的宽高和位置都按它插值。
 */
@Composable
fun PhoneBottomBar(
    state: MusicUiState,
    position: State<Long>,
    selected: String,
    actions: MusicActions,
    onSelect: (String) -> Unit,
    onOpenQueue: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val selection = LocalSelectionChrome.current?.current?.takeIf { it.showDock }
    val reduceMotion = LocalAppearance.current.reduceMotion
    // 多选栏在时不收：操作不能被收没
    val target = if (compact && state.current != null && selection == null) 1f else 0f
    val fraction by animateFloatAsState(
        target,
        if (reduceMotion) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "barCompact",
    )
    val tabs = visibleTabs()
    Layout(
        contents = listOf(
            {
                if (selection != null) {
                    SelectionActionDock(selection, Modifier.liquidGlass(CircleShape, alpha = { 1f - selection.state.backProgress }), glass = true)
                } else if (state.current != null) {
                    MiniPlayer(state, position, actions, onOpenQueue, fraction)
                }
            },
            {
                NavCapsule(selected, tabs, onSelect, fraction, selection?.state?.let { { it.exit() } })
            },
        ),
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = FloatingMargin, vertical = FloatingBottom)
            .glassContainer(MergeDistance),
    ) { (mini, nav), constraints ->
        val width = constraints.maxWidth
        val pad = PillPadding.roundToPx()
        // 360dp 级的屏幕放不下 5 项的 376dp；收窄到可用宽度，各项 weight 平分，右边才不会被切
        val navExpanded = (tabs.size * PillItemWidth.roundToPx() + pad * 2).coerceAtMost(width)
        val miniCompact = CompactMiniWidth.roundToPx()
        // 紧凑时两块并排，导航项收成只留图标；屏幕窄就再收一点
        val navCompact = ((width - miniCompact - pad * 2) / tabs.size).coerceAtMost(CompactItemWidth.roundToPx()) * tabs.size + pad * 2
        // 展开时迷你播放器跟导航胶囊同宽，两块的左右边才对得齐
        val miniWidth = lerp(navExpanded, miniCompact, fraction)
        val m = mini.firstOrNull()?.measure(Constraints(minWidth = miniWidth, maxWidth = miniWidth))
        val navWidth = lerp(navExpanded, navCompact, fraction)
        val n = nav.first().measure(Constraints(minWidth = navWidth, maxWidth = navWidth))
        val gap = (MiniGap * (1f - fraction.coerceAtMost(1f))).roundToPx()
        // 起点是展开时的左对齐（跟迷你播放器同一条左边），终点是紧贴迷你播放器右边；按两端插值，右边才不会滑出屏幕
        val navX = if (m == null) (width - n.width) / 2 else lerp(0, miniCompact, fraction)
        val navY = if (m == null) 0 else lerp(m.height + gap, (m.height - n.height) / 2, fraction)
        layout(width, maxOf(m?.height ?: 0, navY + n.height)) {
            m?.place(0, 0)
            n.place(navX, navY)
        }
    }
}

/**
 * 导航胶囊：全圆角玻璃，项是 24dp 图标放在 56×32 的指示器里、下面 12sp 字，选中是实心图标加 secondaryContainer 指示器，
 * 水波纹只铺在指示器上，读屏是带选中态的 Tab。紧凑时标签连同高度一起收掉，只留图标。
 */
@Composable
private fun NavCapsule(
    selected: String,
    tabs: List<TopTab>,
    onSelect: (String) -> Unit,
    fraction: Float,
    onExitSelection: (() -> Unit)?,
) {
    val shape = ContinuousRoundedCornerShape(percent = 50)
    val haptic = LocalHapticFeedback.current
    val index = tabs.indexOfFirst { it.route == selected }
    // 按住胶囊左右滑切到相邻标签页（右滑上一个、左滑下一个），到头停住；读屏有同样的自定义操作
    val switchTab = { step: Int ->
        tabs.getOrNull(index + step)?.let {
            onExitSelection?.invoke()
            onSelect(it.route)
        }
    }
    val currentSwitch by rememberUpdatedState(switchTab)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = lerp(NavBarHeight, CompactHeight, fraction))
            .liquidGlass(shape)
            .clip(shape)
            .pointerInput(Unit) {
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
                        total += change.position.x - change.previousPosition.x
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
            .padding(horizontal = PillPadding)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val on = selected == tab.route
            NavItem(tab, on, fraction) {
                // 普通导航保持可用，但选择状态属于当前页面，不能带去另一个入口。
                onExitSelection?.invoke()
                onSelect(tab.route)
            }
        }
    }
}

@Composable
private fun RowScope.NavItem(tab: TopTab, selected: Boolean, fraction: Float, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .selectable(selected = selected, onClick = onClick, role = Role.Tab, interactionSource = interaction, indication = null),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(56.dp, 32.dp)
                .clip(CircleShape)
                .then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
                .clickable(interactionSource = interaction, indication = ripple(), role = Role.Tab, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (selected) tab.selectedIcon else tab.icon,
                null,
                Modifier.size(24.dp),
                tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            tab.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(top = 4.dp)
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    // 紧凑时把标签的高度一起收掉，图标才在胶囊正中
                    val height = (placeable.height * (1f - fraction).coerceAtLeast(0f)).roundToInt()
                    layout(placeable.width, height) { placeable.place(0, 0) }
                },
        )
    }
}

/**
 * 悬浮胶囊迷你播放器。点按按设置打开播放页或海报墙，左滑下一首、右滑打开来源歌单并定位当前歌曲，
 * 上滑总是展开播放页，长按打开队列；手势都有对应的按钮或读屏自定义操作，读屏用户不需要手势。
 * [fraction] 收到 1 时只剩封面和播放键。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MiniPlayer(
    state: MusicUiState,
    position: State<Long>,
    actions: MusicActions,
    onOpenQueue: () -> Unit,
    fraction: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val song = state.current ?: return
    val drag = rememberSettlingOffsetState()
    val threshold = with(LocalDensity.current) { 112.dp.toPx() }
    // 手势协程不随重组重启，阈值和回调都从最新状态读取
    val currentThreshold by rememberUpdatedState(threshold)
    val currentActions by rememberUpdatedState(actions)
    val container = MaterialTheme.colorScheme.secondaryContainer
    val shape = ContinuousRoundedCornerShape(lerp(20.dp, CompactHeight / 2, fraction))
    val source = state.currentSource?.providerName ?: song.source
    val nextLabel = if (song.isChapter) "下一章" else "下一首"
    val queueLabel = if (song.isChapter) "打开目录" else "打开播放队列"
    // 收窄途中这些内容先淡出，胶囊再收
    val detailAlpha = { (1f - fraction * 2f).coerceAtLeast(0f) }
    Box(
        modifier
            .fillMaxWidth()
            .height(lerp(MiniHeight, CompactHeight, fraction))
            .sharedNowPlayingSheet(),
    ) {
        Row(
            Modifier
                .fillMaxSize()
                // 玻璃是透的：没在拖动时这层不能露出来
                .graphicsLayer { alpha = if (drag.offset != 0f) detailAlpha() else 0f }
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(start = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.MyLocation, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                if (song.isChapter) "打开听书播放页" else "打开来源歌单",
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Row(
            Modifier
                .fillMaxSize()
                .offset { IntOffset(drag.offset.roundToInt(), 0) }
                .liquidGlass(shape, pressedScale = 1.02f, fallback = container)
                .clip(shape)
                .miniPlayerProgress(position, state.duration, state.current?.isLive == true)
                .combinedClickable(
                    onClickLabel = if (song.isChapter) "打开听书播放页" else state.miniPlayerTarget.openLabel,
                    onLongClickLabel = queueLabel,
                    onClick = actions::openNowPlaying,
                    onLongClick = onOpenQueue,
                )
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { drag.begin() },
                        onDragEnd = {
                            val value = drag.offset
                            if (abs(value) > currentThreshold) {
                                if (value < 0) currentActions.transport("next") else currentActions.openPlaybackOrigin()
                            }
                            drag.settle()
                        },
                        onDragCancel = { drag.settle() },
                    ) { change, amount ->
                        change.consume()
                        drag.add(amount * 0.6f)
                    }
                }
                .pointerInput(Unit) {
                    var total = 0f
                    detectVerticalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = { if (total < -currentThreshold / 2) currentActions.openPlayer() },
                    ) { change, amount ->
                        change.consume()
                        total += amount
                    }
                }
                .semantics {
                    contentDescription = "正在播放 ${song.title}，${song.displayArtist}"
                    customActions = listOfNotNull(
                        CustomAccessibilityAction(nextLabel) { actions.transport("next"); true },
                        CustomAccessibilityAction(if (song.isChapter) "上一章" else "上一首") { actions.transport("previous"); true },
                        if (song.isChapter) null else CustomAccessibilityAction("打开来源歌单并定位当前歌曲") { actions.openPlaybackOrigin(); true },
                        CustomAccessibilityAction(queueLabel) { onOpenQueue(); true },
                        // 点按去了海报墙时，上滑展开播放页要有对应的读屏操作
                        if (!song.isChapter && state.miniPlayerTarget == MiniPlayerTarget.PosterWall) {
                            CustomAccessibilityAction("打开播放页") { actions.openPlayer(); true }
                        } else {
                            null
                        },
                    )
                }
                .padding(start = lerp(8.dp, 6.dp, fraction), end = lerp(4.dp, 0.dp, fraction.coerceAtMost(1f))),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(lerp(12.dp, 4.dp, fraction)),
        ) {
            Cover(song.cover, song.title, lerp(48.dp, 40.dp, fraction), Modifier.sharedNowPlayingCover(RoundedCornerShape(12.dp)), corner = 12.dp)
            // 整行的读屏文案已包含歌名和歌手，这里的文字不再单独读
            Column(Modifier.weight(1f).clearAndSetSemantics {}.graphicsLayer { alpha = detailAlpha() }) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${song.displayArtist} · $source",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PlayPauseButton(state.playing, { actions.transport("play") }, size = PlayButtonSize.Mini)
            Box(Modifier.graphicsLayer { alpha = detailAlpha() }) {
                com.github.mytv.music.listening.SwitchQueueButton(actions.model, song.isChapter)
            }
            IconButton(
                onClick = { actions.transport("next") },
                modifier = Modifier.size(48.dp).graphicsLayer { alpha = detailAlpha() },
            ) {
                Icon(Icons.Filled.SkipNext, nextLabel, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

/** 整条迷你播放器底边的 2dp 进度；只在绘制阶段读进度，不触发其他内容重组。 */
@Composable
private fun Modifier.miniPlayerProgress(position: State<Long>, duration: Long, live: Boolean = false): Modifier {
    val progressColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.12f)
    return drawBehind {
        val fraction = if (!live && duration > 0) (position.value.toFloat() / duration).coerceIn(0f, 1f) else 0f
        val lineHeight = 2.dp.toPx()
        val topLeft = Offset(0f, size.height - lineHeight)
        drawRect(trackColor, topLeft = topLeft, size = Size(size.width, lineHeight))
        drawRect(progressColor, topLeft = topLeft, size = Size(size.width * fraction, lineHeight))
    }
}
