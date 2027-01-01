package com.github.mytv.music.ui.settings

import android.app.Application
import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.github.mytv.music.data.BackupGroup
import com.github.mytv.music.data.BackupSnapshot
import com.github.mytv.music.data.SettingsBackup
import com.github.mytv.music.data.SwipePrefsCodec
import com.github.mytv.music.ui.MusicActions
import com.github.mytv.music.ui.components.AppWindow
import com.github.mytv.music.ui.components.DeviceKind
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.theme.Appearance
import com.github.mytv.music.ui.theme.FontScale
import com.github.mytv.music.ui.theme.MyMusicTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w900dp-h1400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupDialogsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun storagePageUsesSelectedTvLayoutOnTabletWidth() {
        // 只打开正式页的导出弹窗，不启动播放器、联网或调用文件选择器。
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val actions = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, MusicActions::class.java) as MusicActions
        render(DeviceKind.Tv, {
            StorageSettingsScreen(0L, 0L, 0, {}, {}, 256, {}, {}, actions, {}, embedded = true)
        }) {
            compose.onNodeWithText("导出设置").performClick()
            compose.onNodeWithText("仅保存适合当前电视的布局").assertIsDisplayed()
        }
    }

    @Test
    fun emptySwipeListsMeanNoButtonsOnEitherSide() {
        val settings = mutablePreferencesOf(SwipePrefsCodec.start to "", SwipePrefsCodec.end to "")
        preview(BackupSnapshot(settings, emptyMap(), emptyMap())) {
            compose.onAllNodesWithText("无按钮").assertCountEquals(2)
        }
    }

    @Test
    fun localAnimationPresetsAreNotPresentedAsClassic() {
        val mode = stringPreferencesKey("lyric_visualizer")
        fun snapshot(value: String) = BackupSnapshot(mutablePreferencesOf(mode to value), mapOf("qq:1" to value), emptyMap())
        preview(snapshot("amll"), snapshot("rush#k3f9")) {
            compose.onAllNodesWithText("本机自定义预设").assertCountEquals(2)
            compose.onAllNodesWithText("AMLL").assertCountEquals(2)
        }
    }

    @Test
    fun switchingSectionsKeepsChoicesAndNeverWritesReadOnlyItems() {
        val incoming = BackupSnapshot(mutablePreferencesOf(), emptyMap(),
            mapOf("qq:1" to 300L, "qq:2" to 400L, "qq:3" to 500L, "qq:4" to 600L))
        val local = BackupSnapshot(mutablePreferencesOf(), emptyMap(), mapOf("qq:1" to 100L, "qq:2" to 200L, "qq:3" to 500L))
        var written: Set<String>? = null
        preview(incoming, local, onRestore = { written = it }) {
            compose.onNodeWithText("本组全部用备份").performClick()
            compose.onNodeWithText("400 毫秒").assertIsSelected()
            compose.onNodeWithText("本组全部保留").performClick()
            compose.onNodeWithText("400 毫秒").assertIsNotSelected()
            compose.onNodeWithText("300 毫秒").performClick()
            compose.onNodeWithText("新增 1").performClick()
            compose.onNodeWithText("600 毫秒").assertIsDisplayed()
            compose.onNodeWithText("只读 1").performClick()
            compose.onNodeWithText("相同", substring = true).assertIsDisplayed()
            compose.onNodeWithText("下一步").performClick()
            compose.onNodeWithText("100 毫秒 → 300 毫秒").assertIsDisplayed()
            compose.onNodeWithText("确认恢复").performClick()
            compose.runOnIdle { org.junit.Assert.assertEquals(setOf("offset:qq:1", "offset:qq:4"), written) }
        }
    }

    @Test
    fun newGroupCanBeClearedAndPartiallyRestored() {
        val incoming = BackupSnapshot(mutablePreferencesOf(), emptyMap(), mapOf("qq:1" to 300L, "qq:2" to 400L))
        var written: Set<String>? = null
        preview(incoming, onRestore = { written = it }) {
            compose.onNodeWithText("本组全不选").performClick()
            compose.onNodeWithText("下一步").assertIsNotEnabled()
            compose.onNodeWithText("本组全选").performClick()
            compose.onNodeWithText("400 毫秒").performClick()
            compose.onNodeWithText("下一步").performClick()
            compose.onNodeWithText("确认恢复").performClick()
            compose.runOnIdle { org.junit.Assert.assertEquals(setOf("offset:qq:1"), written) }
        }
    }

    @Test
    fun conflictUsesSettingsLabelsThroughConfirmation() {
        fun snapshot(mode: String, blur: String) = BackupSnapshot(mutablePreferencesOf(
            stringPreferencesKey("crossfade_mode") to mode, stringPreferencesKey("blur_mode") to blur,
        ), emptyMap(), emptyMap())
        preview(snapshot("Fade", "On"), snapshot("Automix", "Auto")) {
            compose.onNodeWithText("智能过渡").assertIsSelected()
            compose.onNodeWithText("交叉淡化").performClick()
            compose.onNodeWithText("自动").assertIsSelected()
            compose.onNodeWithText("开").performClick()
            compose.onNodeWithText("下一步").performClick()
            compose.onNodeWithText("智能过渡 → 交叉淡化").assertIsDisplayed()
            compose.onNodeWithText("自动 → 开").assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun largestFontStacksConflictChoices() {
        fun snapshot(ms: Long) = BackupSnapshot(mutablePreferencesOf(), emptyMap(), mapOf("qq:1" to ms))
        preview(snapshot(300), snapshot(100), fontScale = FontScale.Largest) {
            val local = compose.onNodeWithText("100 毫秒").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val backup = compose.onNodeWithText("300 毫秒").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue(backup.top >= local.bottom)
            compose.onNodeWithText("替换 0\n新增 0").assertIsDisplayed()
        }
    }

    @Test
    fun largestFontKeepsBothChoicesTogetherOnWideScreen() {
        fun snapshot(ms: Long) = BackupSnapshot(mutablePreferencesOf(), emptyMap(), mapOf("qq:1" to ms))
        preview(snapshot(300), snapshot(100), fontScale = FontScale.Largest) {
            val local = compose.onNodeWithText("100 毫秒").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val backup = compose.onNodeWithText("300 毫秒").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue(backup.left >= local.right)
        }
    }

    @Test
    fun conflictShowsBothValuesAndOnlyAppliesAfterConfirmation() {
        fun snapshot(ms: Long) = BackupSnapshot(mutablePreferencesOf(), emptyMap(), mapOf("qq:1" to ms))
        var written: Set<String>? = null
        preview(snapshot(300), snapshot(100), onRestore = { written = it }) {
            val local = compose.onNodeWithText("100 毫秒")
            val incoming = compose.onNodeWithText("300 毫秒")
            local.assertIsDisplayed().assertIsSelected()
            incoming.assertIsDisplayed().assertIsNotSelected()
            compose.onNodeWithText("下一步").assertIsNotEnabled()
            incoming.performClick().assertIsSelected()
            local.assertIsNotSelected().performClick().assertIsSelected()
            incoming.performClick()
            compose.onNodeWithText("下一步").performClick()
            compose.onNodeWithText("返回修改").performClick()
            incoming.assertIsSelected()
            compose.runOnIdle { org.junit.Assert.assertNull(written) }
            compose.onNodeWithText("下一步").performClick()
            compose.onNodeWithText("确认恢复").performClick()
            compose.runOnIdle { org.junit.Assert.assertEquals(setOf("offset:qq:1"), written) }
        }
    }

    private fun preview(
        incoming: BackupSnapshot,
        local: BackupSnapshot = BackupSnapshot(mutablePreferencesOf(), emptyMap(), emptyMap()),
        onRestore: (Set<String>) -> Unit = {},
        fontScale: FontScale = FontScale.Standard,
        check: () -> Unit,
    ) {
        val raw = SettingsBackup.encode(incoming, BackupGroup.entries.toSet(), DeviceKind.Phone)
        val plan = SettingsBackup.preview(raw, local, DeviceKind.Phone)
        render(DeviceKind.Phone, { BackupRestoreDialog(plan, {}, onRestore) }, fontScale, check)
    }

    private fun render(kind: DeviceKind, content: @Composable () -> Unit, fontScale: FontScale = FontScale.Standard, check: () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            val base = activity.resources
            // 与 PinnedSearchTest 相同，离线单测没有打包 Material 的辅助说明字符串。
            val strings = object : Resources(base.assets, base.displayMetrics, base.configuration) {
                override fun getText(id: Int): CharSequence = try { super.getText(id) } catch (_: NotFoundException) { "" }
            }
            activity.setContent {
                CompositionLocalProvider(LocalAppWindow provides AppWindow(kind, 900, 1400), LocalResources provides strings) {
                    MyMusicTheme(Appearance(reduceMotion = true, fontScale = fontScale), null, content)
                }
            }
            check()
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
