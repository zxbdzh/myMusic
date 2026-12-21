package com.github.mytv.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.mytv.music.ui.theme.liquidGlass
import kotlin.math.roundToInt

/**
 * 页面骨架。手机和平板用 Large flexible app bar（带副标题，滚动后收成小标题）；
 * 电视没有滚动收起，用一行大标题，右侧放操作。
 * content 收到的 PaddingValues 包含顶栏、系统栏和底部浮层（迷你播放器、导航栏），列表直接用作 contentPadding。
 * 左右留白不在里面：横向滚动的卡片行要贴边，其余内容自己加 LocalAppWindow.current.gutter。
 */
@Composable
fun PageScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    onBack: (() -> Unit)? = null,
    /** 电视空状态页没有可聚焦内容时的兜底焦点：落在顶栏返回键上。 */
    backFocus: FocusRequester? = null,
    large: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    belowHeader: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val window = LocalAppWindow.current
    val overlay = LocalOverlayPadding.current
    if (window.isTv) {
        Column(modifier.fillMaxSize().semantics { paneTitle = title }) {
            TvPageHeader(title, subtitle, onBack, actions, backFocus)
            belowHeader()
            Box(Modifier.weight(1f)) {
                content(PaddingValues(bottom = 48.dp))
            }
        }
        return
    }
    val scroll = if (large) {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    } else {
        TopAppBarDefaults.pinnedScrollBehavior()
    }
    val navigation: @Composable () -> Unit = {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.tvFocusRing(CircleShape)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            }
        }
    }
    // 顶栏叠在内容上面：大顶栏的底色从透明渐变成玻璃，内容滚到它下面才有东西可模糊。
    // 固定顶栏（large = false）没有可用的滚动状态，保持不透明底色。
    val glassOn by remember { derivedStateOf { large && scroll.state.overlappedFraction > 0f } }
    var headerHeight by remember { mutableIntStateOf(0) }
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection).semantics { paneTitle = title },
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0),
        floatingActionButton = floatingActionButton,
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.followTopBar { scroll.state.heightOffset }) {
                content(
                    PaddingValues(
                        top = with(LocalDensity.current) { (headerHeight - scroll.state.heightOffset).toDp() },
                        bottom = overlay.calculateBottomPadding() + 24.dp,
                    ),
                )
            }
            Column(
                Modifier
                    .onSizeChanged { headerHeight = it.height }
                    .then(
                        if (glassOn) {
                            Modifier.liquidGlass(
                                RoundedCornerShape(0.dp),
                                fallback = MaterialTheme.colorScheme.surfaceContainer,
                                alpha = { scroll.state.overlappedFraction },
                            )
                        } else if (large) {
                            // 展开态垫一层页面底色：进程被杀后列表会恢复滚动位置，内容停在顶栏下面，不能透出来
                            Modifier.background(MaterialTheme.colorScheme.surface)
                        } else {
                            Modifier.background(MaterialTheme.colorScheme.surface)
                        },
                    ),
            ) {
                if (large) {
                    LargeFlexibleTopAppBar(
                        // M3 顶栏不给标题加 heading，读屏按标题跳转时找不到页面标题
                        title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        subtitle = if (subtitle.isNotBlank()) ({ Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
                        navigationIcon = navigation,
                        actions = actions,
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                        scrollBehavior = scroll,
                    )
                } else {
                    TopAppBar(
                        title = {
                            Column {
                                Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        navigationIcon = navigation,
                        actions = actions,
                        scrollBehavior = scroll,
                    )
                }
                belowHeader()
            }
        }
    }
}


/**
 * 顶栏收起多少，内容就整体上移多少，同时把底部拉长同样的距离：
 * 首项始终贴着顶栏下沿，列表末尾也还滚得到底。
 */
private fun Modifier.followTopBar(heightOffset: () -> Float): Modifier = layout { measurable, constraints ->
    val shift = if (constraints.hasBoundedHeight) heightOffset().roundToInt() else 0
    val placeable = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight - shift))
    layout(placeable.width, if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height) {
        placeable.place(0, shift)
    }
}
@Composable
private fun TvPageHeader(title: String, subtitle: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit, backFocus: FocusRequester? = null) {
    val window = LocalAppWindow.current
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = window.gutter - if (onBack != null) 12.dp else 0.dp, end = window.gutter, top = 28.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.then(if (backFocus != null) Modifier.focusRequester(backFocus) else Modifier).tvFocusRing(CircleShape),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}
