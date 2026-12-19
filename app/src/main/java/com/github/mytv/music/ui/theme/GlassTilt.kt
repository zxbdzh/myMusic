package com.github.mytv.music.ui.theme

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext

/** 玻璃高光的光源位置，相对玻璃中心，-1..1；没有传感器时停在正中（库自己的默认值）。 */
val LocalGlassTilt = staticCompositionLocalOf<State<Offset>> { mutableStateOf(Offset.Zero) }

/**
 * 设备倾斜时玻璃的高光跟着动：重力传感器给出「世界上方」在屏幕平面上的投影，光源就放在那一侧。
 * 返回 [State]，只在玻璃样式解析时读，改动不触发重组。
 */
@Composable
fun rememberGlassTilt(enabled: Boolean): State<Offset> {
    val context = LocalContext.current
    val tilt = remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(enabled, context) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = if (enabled) manager?.getDefaultSensor(Sensor.TYPE_GRAVITY) else null
        val listener = sensor?.let {
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    // 右边缘下沉时重力 x 为正，光往左（翘起的一侧）走；竖握时重力 y 为负，光在顶部
                    val target = Offset(
                        (-event.values[0] / Gravity).coerceIn(-1f, 1f),
                        (event.values[1] / Gravity).coerceIn(-1f, 1f),
                    )
                    // 低通：传感器有抖动，高光跟着抖会显得晃
                    val current = tilt.value
                    tilt.value = current + (target - current) * Smoothing
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
        }
        if (sensor != null && listener != null) manager?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { if (listener != null) manager?.unregisterListener(listener) }
    }
    return tilt
}

private const val Gravity = SensorManager.GRAVITY_EARTH
private const val Smoothing = 0.12f
