package com.github.mytv.music.data.update

import com.github.mytv.music.data.MirrorKind
import com.github.mytv.music.data.MirrorRoute
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

/** 更新清单的 schema 标识；解析成功但 schema 不符的正文一律不算清单。 */
internal const val MANIFEST_SCHEMA = "mymusic.update"

/**
 * 单条线路的等待上限。检查更新分「直连」和「镜像」两个阶段，
 * 每个阶段都只等这么久，所以一次检查的总耗时上界是它的两倍，不会叠加所有坏线路。
 */
internal const val MANIFEST_ROUTE_TIMEOUT_MS = 3_000L

/** 一次更新检查的裁决结果。 */
internal sealed interface UpdateCheckResult {
    /**
     * 同仓库 GitHub 直连返回了不高于已装版本的清单：这就是最新版。
     * 直连是唯一权威来源，镜像只是兜底，所以此时不再看镜像。
     */
    data class Latest(val manifest: UpdateManifest) : UpdateCheckResult

    /** 至少一条线路确认了更高的构建号：按最高版本提示更新。 */
    data class Update(val manifest: UpdateManifest) : UpdateCheckResult

    /**
     * 直连不可用，只拿到镜像返回的旧清单（构建号不高于已装版本）。
     * 镜像可能只是缓存没同步（现场就是 `cors.isteed.cc` 的 `cf-cache-status: HIT`），
     * 所以既不能报「已是最新版本」，也不能凭空报更新。
     */
    data class Unconfirmed(
        val highestVersionCode: Long,
        val sources: List<String>,
    ) : UpdateCheckResult

    /** 一条可用清单都没拿到（全部线路失败 / 超时 / 正文不是本应用的清单）。 */
    data object Unavailable : UpdateCheckResult
}

/**
 * 更新清单的抓取与裁决，[com.github.mytv.music.data.update.UpdateRepository] 每次检查更新都会走这里。
 *
 * 规则（按优先级）：
 * 1. 先试同仓库 GitHub 直连。它拿到的清单直接决定「已是最新」还是「有新版本」。
 * 2. 直连失败或超时才退回镜像，镜像并发抓取；只要有一条给出更高构建号就报更新。
 * 3. 只有镜像旧清单时返回 [UpdateCheckResult.Unconfirmed]，交给调用方如实提示无法确认。
 *
 * 线路顺序只影响用户偏好，不参与裁决：即使「GitHub 直连」被测速排到末尾，
 * 或者某条快镜像先返回旧清单，也不会改变结论。
 */
internal class UpdateManifestChecker(
    private val manifestUrl: String,
    private val fetch: suspend (String) -> String?,
    private val perRouteTimeoutMs: Long = MANIFEST_ROUTE_TIMEOUT_MS,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(routes: List<MirrorRoute>, currentVersionCode: Long): UpdateCheckResult {
        // 同一地址只请求一次；拼不出地址的线路（例如只服务 raw 的镜像）直接跳过。
        val targets = routes
            .mapNotNull { route -> route.urlFor(manifestUrl)?.let { route to it } }
            .distinctBy { it.second }
        if (targets.isEmpty()) return UpdateCheckResult.Unavailable
        val (direct, mirrors) = targets.partition { (route, _) -> route.isDirectSource() }

        // 直连只会有一条；返回清单就据它裁决，不把决定权交给可能缓存旧清单的镜像。
        val directManifest = direct.firstOrNull()?.let { (_, url) -> fetchManifestOrNull(url) }
        if (directManifest != null) {
            return if (directManifest.versionCode > currentVersionCode) {
                UpdateCheckResult.Update(directManifest)
            } else {
                UpdateCheckResult.Latest(directManifest)
            }
        }

        // 直连不可用（被墙 / 403 / 限流）才走镜像。并发抓、各自超时，
        // 总等待接近「一条线路的超时」，不会串行等完所有坏镜像。
        val mirrorManifests = coroutineScope {
            mirrors.map { (route, url) ->
                async { route to fetchManifestOrNull(url) }
            }.awaitAll().mapNotNull { (route, manifest) -> manifest?.let { route to it } }
        }
        val highest = mirrorManifests.maxByOrNull { it.second.versionCode }
            ?: return UpdateCheckResult.Unavailable
        return if (highest.second.versionCode > currentVersionCode) {
            UpdateCheckResult.Update(highest.second)
        } else {
            UpdateCheckResult.Unconfirmed(
                highestVersionCode = highest.second.versionCode,
                sources = mirrorManifests.map { it.first.label }.distinct(),
            )
        }
    }

    /** 抓一次清单；请求失败、超时、JSON 不合法或 schema 不对都当作这条线路没给答案。 */
    private suspend fun fetchManifestOrNull(url: String): UpdateManifest? {
        val body = withTimeoutOrNull(perRouteTimeoutMs) { fetch(url) } ?: return null
        val manifest = runCatching { json.decodeFromString<UpdateManifest>(body) }.getOrNull() ?: return null
        return manifest.takeIf { it.schema == MANIFEST_SCHEMA }
    }

    /** 前缀为空的 PREFIX 线路就是源站直连，其余都是转发镜像。 */
    private fun MirrorRoute.isDirectSource(): Boolean =
        kind == MirrorKind.PREFIX && prefix.isEmpty()
}
