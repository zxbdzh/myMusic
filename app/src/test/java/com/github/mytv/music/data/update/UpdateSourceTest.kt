package com.github.mytv.music.data.update

import com.github.mytv.music.data.GithubMirror
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 更新源按包类型分开：官方包跟随上游 Releases，共存包只能跟随 fork。
 *
 * 这两条 URL 由构建期 [com.github.mytv.music.BuildConfig.UPDATE_REPOSITORY] 推导，
 * 所以这里既验证推导函数本身，也验证两个仓库推出来的结果确实不同——
 * 一旦有人把仓库名写死回常量，或者共存包又指回官方，这个测试就会失败。
 */
class UpdateSourceTest {
    @Test
    fun failedDownloadCoolsDownWithoutBlockingOfflineRecovery() {
        val direct = GithubMirror.Direct.toRoute()
        val mirror = GithubMirror.ProxyNet.toRoute()
        val routes = listOf(direct, mirror)
        assertEquals(listOf(mirror), routes.readyForDownload(mapOf(direct.id to 30L), 10L))
        assertEquals(routes, routes.readyForDownload(mapOf(direct.id to 30L), 30L))
        assertEquals(routes, routes.readyForDownload(routes.associate { it.id to 30L }, 10L))
    }

    private val upstream = "mytv-android/myMusic"
    private val fork = "zxbdzh/myMusic"

    @Test
    fun manifestUrlPointsAtLatestReleaseAsset() {
        // 与 CI 发布的资产名 update.json 对齐：releases/latest/download/<asset>
        assertEquals(
            "https://github.com/mytv-android/myMusic/releases/latest/download/update.json",
            manifestUrlFor(upstream),
        )
        assertEquals(
            "https://github.com/zxbdzh/myMusic/releases/latest/download/update.json",
            manifestUrlFor(fork),
        )
    }

    @Test
    fun releasesUrlSharesTheSameRepositoryAsTheManifest() {
        assertEquals("https://github.com/mytv-android/myMusic/releases", releasesUrlFor(upstream))
        assertEquals("https://github.com/zxbdzh/myMusic/releases", releasesUrlFor(fork))
        // 下载页与清单必须同仓库，否则会出现「检查到新版本、点开却是另一个仓库」
        assertEquals(manifestUrlFor(fork).substringBefore("/releases/"), releasesUrlFor(fork).removeSuffix("/releases"))
    }

    @Test
    fun coexistAndOfficialNeverResolveToTheSameSource() {
        // 两种包各自解析出的清单与下载页都不能重合，这是「共存包走 fork」的硬要求
        assertNotEquals(manifestUrlFor(upstream), manifestUrlFor(fork))
        assertNotEquals(releasesUrlFor(upstream), releasesUrlFor(fork))
    }

    @Test
    fun repositoryNameIsNormalizedBeforeUse() {
        // 配置里手滑写了首尾空白或结尾斜杠，也不该拼出双斜杠地址
        assertEquals(manifestUrlFor(upstream), manifestUrlFor("  mytv-android/myMusic/  "))
        assertTrue(releasesUrlFor(" zxbdzh/myMusic ").endsWith("/zxbdzh/myMusic/releases"))
    }

    @Test
    fun builtVariantUsesTheSourceMatchingItsPackageName() {
        // 直接读当前构建产物里的值：共存包（.coexist 后缀）必须指向 fork，其余指向上游。
        // 跑 coexist 变体的单测时这条会换成 fork 分支，等于两种包各验证一次。
        val repository = com.github.mytv.music.BuildConfig.UPDATE_REPOSITORY
        val applicationId = com.github.mytv.music.BuildConfig.APPLICATION_ID
        val expected = if (applicationId.endsWith(".coexist")) fork else upstream
        assertEquals("包名 $applicationId 的更新源不对", expected, repository)
    }
}
