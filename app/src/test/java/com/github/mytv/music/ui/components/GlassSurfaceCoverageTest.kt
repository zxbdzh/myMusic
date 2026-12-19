package com.github.mytv.music.ui.components

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 功能层浮层必须走应用自己的封装（AdaptiveSheet / AppAlertDialog / AppDropdownMenu / AppSnackbar），
 * 直接用 material3 的容器就会漏掉玻璃。新增浮层时这个测试会点名。
 */
class GlassSurfaceCoverageTest {
    private val banned = Regex(
        """(?<![A-Za-z0-9_])(SnackbarHost|Snackbar|AlertDialog|BasicAlertDialog|DropdownMenu|ModalBottomSheet|TooltipBox|PlainTooltip)\("""
    )
    private val stringLiteral = Regex("\"[^\"]*\"")
    private val blockComment = Regex("""/\*[\s\S]*?\*/""")

    /** 封装本身要直接用 material3 的容器。 */
    private val wrappers = setOf("ui/components/AppDialogs.kt", "ui/components/Sheets.kt")

    /** 有意保留的特例：路径 → 原因。 */
    private val allowed = mapOf(
        "ui/components/SwipeActions.kt" to "左滑操作提示：全仓库只此一处，背后没有内容可模糊，保持实底",
    )

    @Test
    fun functionalOverlaysUseAppWrappers() {
        val root = File("src/main/java/com/github/mytv/music")
        assertTrue("找不到源码目录：${root.absolutePath}", root.isDirectory)
        val hits = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            if (path in wrappers || path in allowed) return@forEach
            // 先抹掉字符串和注释，避免把 "audio/*" 这类内容当成注释起点
            val text = file.readText()
                .replace(stringLiteral, "\"\"")
                .replace(blockComment) { m -> m.value.map { if (it == '\n') '\n' else ' ' }.joinToString("") }
            text.lines().forEachIndexed { index, raw ->
                banned.find(raw.substringBefore("//"))?.let { hits += "$path:${index + 1}: ${it.groupValues[1]}(" }
            }
        }
        assertTrue("功能层浮层必须走应用封装：\n${hits.joinToString("\n")}", hits.isEmpty())
    }
}
