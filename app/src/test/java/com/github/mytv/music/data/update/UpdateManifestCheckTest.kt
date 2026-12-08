package com.github.mytv.music.data.update

import com.github.mytv.music.data.GithubMirror
import com.github.mytv.music.data.MirrorRoute
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 更新清单的离线回归：这条测试直接驱动生产代码 [UpdateManifestChecker]，
 * 输入是应用真实会用的候选线路（含 GitHub 直连）与真实时机下的清单正文。
 *
 * 事故背景（用户 #869，共存包构建 108）：检查更新只按测速顺序取第一条 schema 正确的清单，
 * 只要那条是缓存过期的镜像（`cors.isteed.cc` 返回 108、`Age` 近两小时）就报「已是最新版本」，
 * 而 fork 的 `coexist-v1.1.109` 早已发布。本测试固定住这条链路：
 * 1. 同仓库 GitHub 直连的有效清单决定「是否已有最新版」；
 * 2. 直连失败/超时才退回镜像，且不能因第一条旧清单就停；
 * 3. 只有镜像旧清单时只能说「无法确认」，不能报最新；
 * 4. 线路顺序（以前被测速重排过）不得影响裁决，总耗时有上界。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UpdateManifestCheckTest {

    private val manifestUrl = manifestUrlFor(FORK)

    private val installedCode = 108L

    @Test
    fun fastStaleMirrorDoesNotHideNewerDirectManifest() = runTest {
        // 现场复现：镜像 0.8s 先返回 108，直连 1.47s 才返回 109。
        val result = checker(
            bodies = mapOf(
                urlOf(GithubMirror.CorsIsteed) to manifestJson(108),
                urlOf(GithubMirror.Direct) to manifestJson(109),
            ),
            delays = mapOf(urlOf(GithubMirror.Direct) to 1_470L),
            perRouteTimeoutMs = 5_000L,
        ).check(listOf(mirror(GithubMirror.CorsIsteed), direct()), installedCode)

        assertEquals(109L, result.updateVersionCode())
    }

    @Test
    fun directManifestAtInstalledVersionIsAuthoritative() = runTest {
        // 直连（同仓库权威来源）说最新就是 108，即便某条镜像缓存里出现更高的构建号也不该提示更新。
        val result = checker(
            bodies = mapOf(
                urlOf(GithubMirror.Direct) to manifestJson(108),
                urlOf(GithubMirror.CorsIsteed) to manifestJson(109),
            ),
        ).check(listOf(direct(), mirror(GithubMirror.CorsIsteed)), installedCode)

        assertTrue("直连返回当前版本时应判定已是最新，实际 $result", result is UpdateCheckResult.Latest)
        assertEquals(108L, (result as UpdateCheckResult.Latest).manifest.versionCode)
    }

    @Test
    fun directUnreachableStillFindsUpdateAfterAStaleMirror() = runTest {
        // 直连不可达，镜像先吐 108 再吐 109：回退不能在第一条旧清单停下。
        val result = checker(
            bodies = mapOf(
                urlOf(GithubMirror.CorsIsteed) to manifestJson(108),
                urlOf(GithubMirror.Ghfast) to manifestJson(109),
            ),
            hanging = setOf(urlOf(GithubMirror.Direct)),
        ).check(
            listOf(direct(), mirror(GithubMirror.CorsIsteed), mirror(GithubMirror.Ghfast)),
            installedCode,
        )

        assertEquals(109L, result.updateVersionCode())
    }

    @Test
    fun staleMirrorsWithoutDirectAreUnconfirmedNotLatest() = runTest {
        // 只有镜像的旧清单、直连无法确认：既不能报「已是最新」，也不能凭空报更新。
        val result = checker(
            bodies = mapOf(
                urlOf(GithubMirror.CorsIsteed) to manifestJson(108),
                urlOf(GithubMirror.Ghfast) to manifestJson(108),
            ),
            hanging = setOf(urlOf(GithubMirror.Direct)),
        ).check(
            listOf(mirror(GithubMirror.CorsIsteed), direct(), mirror(GithubMirror.Ghfast)),
            installedCode,
        )

        assertTrue("只有镜像旧清单时应为无法确认，实际 $result", result is UpdateCheckResult.Unconfirmed)
        result as UpdateCheckResult.Unconfirmed
        assertEquals(108L, result.highestVersionCode)
        assertEquals(setOf(GithubMirror.CorsIsteed.label, GithubMirror.Ghfast.label), result.sources.toSet())
    }

    @Test
    fun noUsableManifestAtAllIsUnavailable() = runTest {
        val result = checker(
            bodies = mapOf(
                // 镜像返回 HTML 反爬页 / 别家的 JSON：解析不出来就不能当成更新清单。
                urlOf(GithubMirror.CorsIsteed) to "<html>blocked</html>",
                urlOf(GithubMirror.Ghfast) to "{\"schema\":\"other.app\"}",
            ),
            hanging = setOf(urlOf(GithubMirror.Direct)),
        ).check(listOf(direct(), mirror(GithubMirror.CorsIsteed), mirror(GithubMirror.Ghfast)), installedCode)

        assertTrue("没有任何可用清单时应为不可用，实际 $result", result is UpdateCheckResult.Unavailable)
    }

    @Test
    fun directIsAuthoritativeEvenWhenProbeOrderPutItLast() = runTest {
        // 「GitHub 直连」被测速重排到末尾也不该改变裁决：直连有效清单优先。
        val result = checker(
            bodies = mapOf(
                urlOf(GithubMirror.CorsIsteed) to manifestJson(108),
                urlOf(GithubMirror.Ghfast) to manifestJson(108),
                urlOf(GithubMirror.Direct) to manifestJson(109),
            ),
            delays = mapOf(urlOf(GithubMirror.Direct) to 2_000L),
            perRouteTimeoutMs = 5_000L,
        ).check(
            listOf(mirror(GithubMirror.CorsIsteed), mirror(GithubMirror.Ghfast), direct()),
            installedCode,
        )

        assertEquals(109L, result.updateVersionCode())
    }

    @Test
    fun hangingRoutesStayWithinBoundedCheckTime() = runTest {
        // 直连和镜像全部挂起：检查不能串行等每条坏线路，总耗时应接近两个阶段的上限。
        val perRoute = 1_000L
        val result = checker(
            hanging = setOf(
                urlOf(GithubMirror.Direct),
                urlOf(GithubMirror.CorsIsteed),
                urlOf(GithubMirror.Ghfast),
                urlOf(GithubMirror.ThreeW),
            ),
            perRouteTimeoutMs = perRoute,
        ).check(
            listOf(
                direct(),
                mirror(GithubMirror.CorsIsteed),
                mirror(GithubMirror.Ghfast),
                mirror(GithubMirror.ThreeW),
            ),
            installedCode,
        )

        assertTrue("全部线路挂起时应为不可用，实际 $result", result is UpdateCheckResult.Unavailable)
        val elapsed = testScheduler.currentTime
        assertTrue(
            "检查耗时 $elapsed ms 超出直连 + 并发镜像两个阶段的上限（${perRoute * 2} ms）",
            elapsed <= perRoute * 2,
        )
    }

    /** 生产同款候选线路：直连前缀为空，其余是镜像前缀。 */
    private fun direct(): MirrorRoute = GithubMirror.Direct.toRoute()

    private fun mirror(route: GithubMirror): MirrorRoute = route.toRoute()

    private fun urlOf(route: GithubMirror): String = route.toRoute().urlFor(manifestUrl)!!

    private fun checker(
        bodies: Map<String, String?> = emptyMap(),
        hanging: Set<String> = emptySet(),
        delays: Map<String, Long> = emptyMap(),
        perRouteTimeoutMs: Long = 300L,
    ): UpdateManifestChecker = UpdateManifestChecker(
        manifestUrl = manifestUrl,
        perRouteTimeoutMs = perRouteTimeoutMs,
        fetch = { url ->
            delays[url]?.let { delay(it) }
            // 一直不返回的线路：由每条线路自己的超时打断，模拟直连被墙或镜像卡住。
            if (url in hanging) delay(Long.MAX_VALUE)
            bodies[url]
        },
    )

    private fun UpdateCheckResult.updateVersionCode(): Long? =
        (this as? UpdateCheckResult.Update)?.manifest?.versionCode

    /** 与真实发布资产同构的最小 update.json；schema 必须是 mymusic.update。 */
    private fun manifestJson(code: Long, name: String = "1.1", notes: String = "修一下检查更新"): String =
        """
        {
          "schema": "mymusic.update",
          "channel": "coexist",
          "versionCode": $code,
          "versionName": "$name",
          "tag": "coexist-v$name.$code",
          "publishedAt": "2026-11-30T08:00:00Z",
          "minSdk": 23,
          "apk": {
            "url": "https://github.com/$FORK/releases/download/coexist-v$name.$code/myMusic-$name-coexist.apk",
            "size": 42424242,
            "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
          },
          "notes": ["$notes"]
        }
        """.trimIndent()

    private companion object {
        const val FORK = "zxbdzh/myMusic"
    }
}
