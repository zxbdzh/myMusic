package com.mytv.mymusic.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import com.mytv.mymusic.MyMusicApp
import com.mytv.mymusic.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSettings

/** 保留真实应用身份，仅跳过与悬浮服务无关的应用初始化。 */
@Implements(MyMusicApp::class)
class LyricsTestApplicationShadow : org.robolectric.shadows.ShadowApplication() {
    @Implementation
    fun onCreate() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34], manifest = Config.NONE, application = MyMusicApp::class,
    shadows = [LyricsTestApplicationShadow::class],
)
// 长句截断断言依赖真实字体宽度；默认 legacy 图形模式下文字宽度为 0，永远排得下。
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingLyricsServiceTest {
    private lateinit var app: MyMusicApp
    private lateinit var service: ServiceController<FloatingLyricsService>
    private val dispatcher = StandardTestDispatcher()
    private val storeScope = CoroutineScope(dispatcher + SupervisorJob())
    private var restoreStore = {}
    private var destroyed = false

    @Before
    fun startWithAnAttachedOverlay() {
        // 每个用例使用自己的主调度器，避免协程缓存上一个 Robolectric 沙箱的 Looper。
        Dispatchers.setMain(dispatcher)
        app = RuntimeEnvironment.getApplication() as MyMusicApp
        installTestStore()
        app.settings = SettingsStore(app)
        ShadowSettings.setCanDrawOverlays(true)
        awaitOnMain {
            app.settings.floatingLyricsEnabled(true)
            assertTrue(app.settings.state.first().floatingLyricsEnabled)
        }
        assertTrue(FloatingLyricsService.sync(app, enabled = true))
        service = Robolectric.buildService(FloatingLyricsService::class.java)
        assertTrue(service.get().application === app)
        service.create().startCommand(0, 1)
        awaitOnMain { FloatingLyricsService.overlayAttached.first { it } }
        assertTrue("撤权前悬浮窗已实际挂载", FloatingLyricsService.overlayAttached.value)
    }

    private fun installTestStore() {
        // 沙箱会复用 SettingsStore 的全局委托，但每条用例的临时目录都会随用例清理。
        val delegate = Class.forName("com.mytv.mymusic.data.AppStoreKt")
            .getDeclaredField("dataStore\$delegate").apply { isAccessible = true }.get(null)
        val instance = delegate.javaClass.getDeclaredField("INSTANCE").apply { isAccessible = true }
        val previous = instance.get(delegate)
        // 沿用真实文件读写，把存储任务放进同一个测试调度器，避免文件替换与测试读盘争抢。
        instance.set(delegate, PreferenceDataStoreFactory.create(scope = storeScope) {
            app.preferencesDataStoreFile("mymusic")
        })
        restoreStore = { instance.set(delegate, previous) }
    }

    @After
    fun tearDown() {
        try {
            if (::service.isInitialized && !destroyed) service.destroy()
            if (::app.isInitialized) awaitOnMain { app.appScope.coroutineContext.job.cancelAndJoin() }
        } finally {
            try {
                // 等存储释放文件，再交还委托并让沙箱清理目录。
                awaitOnMain { storeScope.coroutineContext.job.cancelAndJoin() }
            } finally {
                restoreStore()
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun longLyricsStayOnOneLineForPlainAndKaraokeRenderingAndMissingSecondaryIsHidden() {
        val root = FloatingLyricsService::class.java.getDeclaredField("root")
            .apply { isAccessible = true }.get(service.get()) as ViewGroup
        val texts = (0 until root.childCount).mapNotNull { root.getChildAt(it) as? TextView }
        val primary = texts[0] as FloatingKaraokeText
        val secondary = texts[1]
        val tertiary = texts[2]

        assertEquals(1, primary.maxLines)
        assertEquals(1, secondary.maxLines)
        assertEquals(1, tertiary.maxLines)
        assertEquals(TextUtils.TruncateAt.END, primary.ellipsize)
        assertEquals(TextUtils.TruncateAt.END, secondary.ellipsize)
        assertEquals(TextUtils.TruncateAt.END, tertiary.ellipsize)

        // 窄宽度下主句只排一行，超出部分被省略，而不是折到第二行。
        primary.text = "这是一个用于验证窄宽度下单行省略行为的非常长的歌词内容".repeat(4)
        primary.measure(
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        primary.layout(0, 0, primary.measuredWidth, primary.measuredHeight)
        assertEquals(1, primary.lineCount)
        // 带省略号的行 getLineEnd 仍返回文本末尾，截断只能看 getEllipsisCount。
        assertTrue(ellipsisState(primary), primary.layout.getEllipsisCount(0) > 0)

        // 逐字高亮走同一份 Layout，填色绘制后行数和截断保持不变。
        primary.highlightAt(listOf(FloatingLyricWord(0, primary.text.length, 0, 5_000)), 2_500)
        primary.draw(Canvas(Bitmap.createBitmap(primary.width, primary.height, Bitmap.Config.ARGB_8888)))
        assertEquals(1, primary.lineCount)
        assertTrue(ellipsisState(primary), primary.layout.getEllipsisCount(0) > 0)

        // 双行模式缺少副句时副句隐藏，整体回退成一行。
        val render = FloatingLyricsService::class.java.getDeclaredMethod(
            "render",
            FloatingLyricsContent::class.java,
            Long::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        render.invoke(service.get(), FloatingLyricsContent("主句", emptyList(), false, false), 0L)
        assertEquals(View.GONE, secondary.visibility)
        assertEquals(View.GONE, tertiary.visibility)

        // 两条副行分别落到第二、第三行；副行最多两条由内容层保证。
        render.invoke(service.get(), FloatingLyricsContent("主句", listOf("译文", "下一句"), false, false), 0L)
        assertEquals("译文", secondary.text)
        assertEquals("下一句", tertiary.text)
        assertEquals(View.VISIBLE, secondary.visibility)
        assertEquals(View.VISIBLE, tertiary.visibility)
    }

    @Test
    fun normalDestructionImmediatelyDetachesTheActualOverlay() {
        val windowManager = serviceWindowManager()
        val windows = (shadowOf(windowManager) as org.robolectric.shadows.ShadowWindowManagerImpl).views.toList()
        assertTrue(windows.any { it.isAttachedToWindow })
        destroyService()
        assertFalse(FloatingLyricsService.overlayAttached.value)
        assertTrue(windows.none { it.isAttachedToWindow })
    }

    @Test
    fun delayedStartAfterStopCannotAttachAnOverlay() {
        destroyService()
        assertTrue(FloatingLyricsService.sync(app, enabled = true))
        assertTrue(FloatingLyricsService.sync(app, enabled = false))

        // 仍交付先前排队的启动，检验服务自身是否会因迟到请求重新挂窗。
        service = Robolectric.buildService(FloatingLyricsService::class.java)
        destroyed = false
        service.create().startCommand(0, 2)
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()
        val windowManager = serviceWindowManager()
        val windows = (shadowOf(windowManager) as org.robolectric.shadows.ShadowWindowManagerImpl).views
        assertTrue(windows.none { it.isAttachedToWindow })
        assertFalse(FloatingLyricsService.overlayAttached.value)
    }

    @Test
    fun foregroundSyncBeforePermissionPollSavesOffAfterServiceDestruction() {
        revokePermission()
        // 不推进轮询时钟，直接走 ViewModel 回前台时调用的入口。
        assertTrue(FloatingLyricsService.sync(app, enabled = true))
        assertStopRequested()
        destroyService()
        assertRevocationReconciled()
    }

    @Test
    fun runningServicePermissionPollSavesOffAfterServiceDestruction() {
        revokePermission()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_001))
        dispatcher.scheduler.advanceTimeBy(1_001)
        dispatcher.scheduler.runCurrent()
        assertStopRequested()
        destroyService()
        assertRevocationReconciled()
    }

    @Test
    fun serviceStartPermissionBranchSavesOffAfterServiceDestruction() {
        revokePermission()
        service.startCommand(0, 2)
        assertStopRequested()
        destroyService()
        assertRevocationReconciled()
    }

    // 悬浮窗挂在服务的显示屏上下文，不能从应用上下文取另一套 WindowManager 来断言。
    private fun serviceWindowManager() = FloatingLyricsService::class.java.getDeclaredField("windowManager")
        .apply { isAccessible = true }.get(service.get()) as android.view.WindowManager

    /** 失败时带上真实排版数据，避免只看到 assertTrue 而无从判断是没换行还是没截断。 */
    private fun ellipsisState(text: FloatingKaraokeText): String {
        val layout = text.layout
        return "maxLines=${text.maxLines} lineCount=${text.lineCount} ellipsisCount=${layout?.getEllipsisCount(0)} " +
            "lineEnd=${layout?.getLineEnd(0)} textLength=${text.text.length} width=${text.width}"
    }

    private fun revokePermission() {
        ShadowSettings.setCanDrawOverlays(false)
        assertFalse(FloatingLyricsService.hasPermission(app))
        assertFalse(FloatingLyricsService.hasPermission(service.get()))
    }

    private fun assertStopRequested() {
        assertFalse(FloatingLyricsService.overlayAttached.value)
        assertEquals(FloatingLyricsService::class.java.name, shadowOf(app).nextStoppedService?.component?.className)
    }

    private fun destroyService() {
        // 销毁服务再等待 DataStore，确保回写不依赖已经取消的服务作用域。
        service.destroy()
        destroyed = true
    }

    private fun assertRevocationReconciled() {
        assertFalse(FloatingLyricsService.overlayAttached.value)
        awaitOnMain { app.settings.state.first { !it.floatingLyricsEnabled } }
    }

    private fun <T> awaitOnMain(block: suspend () -> T): T = runBlocking {
        withTimeout(30_000) {
            // 读写设置也可能等主线程回调；让等待条件与两个队列一起推进。
            val result = async { block() }
            while (!result.isCompleted) {
                dispatcher.scheduler.runCurrent()
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
            result.await()
        }
    }
}
