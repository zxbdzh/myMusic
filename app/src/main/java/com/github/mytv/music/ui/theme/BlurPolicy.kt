package com.github.mytv.music.ui.theme

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/** 实时模糊是否开启。电视和低内存设备在“自动”下关闭。 */
@Immutable
data class BlurPolicy(val enabled: Boolean)

val LocalBlurPolicy = staticCompositionLocalOf { BlurPolicy(enabled = false) }

@Composable
fun rememberBlurPolicy(mode: BlurMode, tv: Boolean): BlurPolicy {
    val context = LocalContext.current
    return remember(mode, tv, context) {
        BlurPolicy(
            enabled = when (mode) {
                BlurMode.On -> true
                BlurMode.Off -> false
                BlurMode.Auto -> Build.VERSION.SDK_INT >= 31 && !tv && !context.isLowRamDevice()
            },
        )
    }
}

fun Context.isTelevision(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature("android.software.leanback")

/** 系统标记的低内存设备（ActivityManager.isLowRamDevice），用于自动关闭高成本模糊。 */
internal fun Context.isLowRamDevice(): Boolean =
    (getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
