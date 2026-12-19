package com.github.mytv.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MenuDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
    // 弹窗底色改成透明，玻璃垫在它下面；模糊关掉时玻璃自己退回 containerColor
    val glass = LocalPlayerHaze.current ?: LocalHazeState.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier.appTapHaptics().then(
            if (shape is CornerBasedShape) Modifier.liquidGlass(shape, state = glass, fallback = containerColor) else Modifier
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
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(),
    shape: Shape = MenuDefaults.shape,
    containerColor: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 同上：菜单底色改成透明，玻璃垫在它下面
    val glass = LocalPlayerHaze.current ?: LocalHazeState.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.appTapHaptics().then(
            if (shape is CornerBasedShape) Modifier.liquidGlass(shape, state = glass, fallback = containerColor) else Modifier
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


private val SnackbarShape = RoundedCornerShape(24.dp)

/**
 * 提示条也是功能层浮层，统一走玻璃。
 * 底色从 M3 的反色改回主题色：浅色主题下玻璃是浅的，反色的白字会糊在上面。
 */
@Composable
private fun Modifier.snackbarGlass(): Modifier {
    val glass = LocalPlayerHaze.current ?: LocalHazeState.current
    val base = MaterialTheme.colorScheme.surfaceContainer
    return liquidGlass(SnackbarShape, state = glass, fallback = base)
        // 提示条常压在列表文字上，着色器的折射会把下面的字翻出来叠在提示文字上，再垫一层底色压住
        .background(base.copy(alpha = 0.45f), SnackbarShape)
}

@Composable
fun AppSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    snackbar: @Composable (SnackbarData) -> Unit = { AppSnackbar(it) },
) {
    SnackbarHost(hostState, modifier, snackbar)
}

@Composable
fun AppSnackbar(snackbarData: SnackbarData, modifier: Modifier = Modifier) {
    Snackbar(
        snackbarData = snackbarData,
        modifier = modifier.snackbarGlass(),
        shape = SnackbarShape,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        actionColor = MaterialTheme.colorScheme.primary,
        actionContentColor = MaterialTheme.colorScheme.primary,
        dismissActionContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun AppSnackbar(
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Snackbar(
        modifier = modifier.snackbarGlass(),
        action = action,
        shape = SnackbarShape,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        actionContentColor = MaterialTheme.colorScheme.primary,
        dismissActionContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        content = content,
    )
}
