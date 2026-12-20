package com.github.mytv.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.github.mytv.music.ui.theme.LocalHazeState
import com.github.mytv.music.ui.theme.LocalPlayerHaze
import com.github.mytv.music.ui.theme.liquidGlass

/** Dialog / Popup 是独立窗口，主窗口根节点的点按检测覆盖不到，统一在各自内容容器上补一层。 */
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
) {
    // 弹窗底色改成透明，玻璃垫在它下面；模糊关掉时自己退回 containerColor
    // 弹窗和菜单都是「厚」材质：压在彩色封面上时 0.75 的 tint 会把整块黄绿糊上来，垫到 0.92
    val glass = LocalPlayerHaze.current ?: LocalHazeState.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier.appTapHaptics().then(
            if (shape is CornerBasedShape) Modifier.liquidGlass(shape, state = glass, fallback = containerColor, tintAlpha = 0.92f) else Modifier
        ),
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = shape,
        containerColor = Color.Transparent,
        iconContentColor = iconContentColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        tonalElevation = tonalElevation,
        properties = properties,
    )
}

@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        Box(Modifier.appTapHaptics()) { content() }
    }
}

@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 电视：菜单关闭后把遥控器焦点还给展开它的那个按钮。
     * 菜单在独立 Popup 窗口里，关闭后主窗口不会自动回到原来的焦点，不还回去 Direction 键会落空、页面切不动。
     */
    restoreFocus: FocusRequester? = null,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    // 和 Material3 DropdownMenu 的默认保持一致：可聚焦的弹窗窗口才能收到遥控器方向键和确认键
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = MenuDefaults.shape,
    containerColor: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 同上：菜单底色改成透明，玻璃垫在它下面
    val glass = LocalPlayerHaze.current ?: LocalHazeState.current
    val tv = LocalAppWindow.current.isTv
    val menuFocus = remember { FocusRequester() }
    // 电视：菜单是独立的 Popup 窗口，打开后里面没有焦点目标，遥控器方向键和确认键落不到菜单项上。
    // 把请求器挂在菜单容器（焦点组）上，打开后落到第一项；和对话框一样要等窗口拿到输入焦点，会被静默拒绝，按帧重试。
    val focusModifier = if (tv) modifier.focusRequester(menuFocus).focusGroup() else modifier
    val focusManager = LocalFocusManager.current
    var wasExpanded by remember { mutableStateOf(false) }
    if (tv) {
        LaunchedEffect(expanded) {
            if (expanded) {
                wasExpanded = true
                // 弹窗拿走输入焦点后主窗口不会自动清掉自己的焦点，背后的触发按钮还会继续画焦点框
                focusManager.clearFocus(force = true)
                menuFocus.requestFocusWithRetry(timeoutMs = 1_000L)
            } else if (wasExpanded) {
                wasExpanded = false
                restoreFocus?.requestFocusWithRetry()
            }
        }
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        // 弹窗和菜单一样是「厚」材质：压在彩色封面上时，0.75 的 tint 会把整块黄绿糊上来，垫到 0.92
        modifier = focusModifier.appTapHaptics().then(
            if (shape is CornerBasedShape) Modifier.liquidGlass(shape, state = glass, fallback = containerColor, tintAlpha = 0.92f) else Modifier
        ),
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = shape,
        containerColor = Color.Transparent,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        content = content,
    )
}

private val SnackbarShape = RoundedCornerShape(20.dp)

/**
 * 提示条统一一种样式：反色深底、白字（和平台 Snackbar 一致）。提示条是纯文字状态，
 * 压在彩色封面和列表上都最深最稳，也不再跟页面底色混成一块浅板。
 */
@Composable
private fun Modifier.noticeSurface(): Modifier =
    clip(SnackbarShape).background(MaterialTheme.colorScheme.inverseSurface)

@Composable
fun AppSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    snackbar: @Composable (SnackbarData) -> Unit = { AppSnackbar(it) },
) {
    SnackbarHost(hostState, modifier, snackbar)
}

/**
 * 提示条：贴在底栏上方的小胶囊，按内容收窄（上限 360dp）、最多两行。
 * 底色用反色（和平台默认提示条一致）：提示条是纯文字状态，压在彩色封面上深底最稳，也不跟页面一个色。
 */
@Composable
fun AppSnackbar(snackbarData: SnackbarData, modifier: Modifier = Modifier) {
    val visuals = snackbarData.visuals
    Row(
        modifier
            // 窄屏留出左右边距，圆角不至于贴着屏幕边
            .padding(horizontal = 12.dp)
            .widthIn(max = 360.dp)
            .noticeSurface()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            visuals.message,
            color = MaterialTheme.colorScheme.surface,
            // 内容短时按文字收窄，长了下到两行再省略，不撑满整屏
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val label = visuals.actionLabel
        if (label != null) {
            TextButton(
                onClick = snackbarData::performAction,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary),
            ) { Text(label) }
        }
    }
}

/** 同一条提示条，内容自己给（AI 分类进度、电视的撤销键都要自定义内容）。 */
@Composable
fun AppSnackbar(
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Row(
        modifier
            .padding(horizontal = 12.dp)
            .widthIn(max = 360.dp)
            .noticeSurface()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.surface) {
            content()
            action?.invoke()
        }
    }
}
