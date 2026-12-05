package com.mytv.mymusic.data.share

import android.content.Context
import android.content.Intent
import com.mytv.mymusic.BuildConfig
import com.tencent.mm.opensdk.modelmsg.SendMessageToWX
import com.tencent.mm.opensdk.modelmsg.WXMediaMessage
import com.tencent.mm.opensdk.modelmsg.WXWebpageObject
import com.tencent.mm.opensdk.openapi.IWXAPI
import com.tencent.mm.opensdk.openapi.IWXAPIEventHandler
import com.tencent.mm.opensdk.openapi.WXAPIFactory

/**
 * 把「分享到微信」真正交给微信客户端。
 *
 * 这是唯一依赖 OpenSDK 的地方：纯逻辑（字段截断、链接校验、缩略图）在 [WeChatShare] 里，
 * 发送器只负责注册、判断可用性和构造 [SendMessageToWX.Req]。
 *
 * AppID 来自构建期注入的 [BuildConfig.WECHAT_APP_ID]，没有配置时明确返回
 * [WeChatShareResult.NotConfigured]，不伪造成功。
 */
internal enum class WeChatShareResult {
    /** 请求已交给微信客户端；用户是否真正发送由微信界面决定。 */
    Dispatched,
    NotConfigured,
    NotInstalled,
    UnsupportedVersion,
    InvalidLink,
    Failed,
}

internal object WeChatShareSender {
    private var api: IWXAPI? = null

    /** 构建时有没有注入 AppID。没有 AppID 也允许展示入口并解释，而不是静默消失。 */
    val configured: Boolean
        get() = BuildConfig.WECHAT_APP_ID.isNotBlank()

    /** 已配置且这台设备装了可用的微信；入口按它决定是否显示。 */
    fun available(context: Context): Boolean {
        val client = client(context) ?: return false
        return runCatching { client.isWXAppInstalled && client.getWXAppSupportAPI() > 0 }.getOrDefault(false)
    }

    /**
     * 分享网页卡片到微信会话。缩略图由调用方先压到 32KB 以内（[weChatThumbnail]），
     * 这里不再处理图片，避免发送路径上再做一遍重活。
     */
    fun shareToSession(
        context: Context,
        url: String,
        title: String,
        description: String,
        thumb: ByteArray?,
    ): WeChatShareResult {
        if (!configured) return WeChatShareResult.NotConfigured
        val client = client(context) ?: return WeChatShareResult.NotConfigured
        if (runCatching { client.isWXAppInstalled }.getOrDefault(false).not()) return WeChatShareResult.NotInstalled
        if (runCatching { client.getWXAppSupportAPI() > 0 }.getOrDefault(false).not()) return WeChatShareResult.UnsupportedVersion
        val link = weChatUrlOrNull(url) ?: return WeChatShareResult.InvalidLink
        return runCatching {
            val webpage = WXWebpageObject().apply { webpageUrl = link }
            val message = WXMediaMessage(webpage).apply {
                this.title = title
                this.description = description
                this.thumbData = thumb
            }
            val req = SendMessageToWX.Req().apply {
                transaction = "mymusic-${System.currentTimeMillis()}"
                this.message = message
                // 只发会话：用户要的是聊天里的链接卡片；朋友圈是另一个场景，先不混在一起
                scene = SendMessageToWX.Req.WXSceneSession
            }
            if (client.sendReq(req)) WeChatShareResult.Dispatched else WeChatShareResult.Failed
        }.getOrElse { WeChatShareResult.Failed }
    }

    /** 微信回调 Activity 用它把 onResp 交给 SDK；没有配置 AppID 时什么也不做。 */
    fun handleIntent(context: Context, intent: Intent, handler: IWXAPIEventHandler) {
        val appId = BuildConfig.WECHAT_APP_ID
        if (appId.isBlank()) return
        runCatching {
            WXAPIFactory.createWXAPI(context, appId, false).handleIntent(intent, handler)
        }
    }

    /** 懒注册并缓存：registerApp 只需一次，重复调用会在每次分享前多发一次广播。 */
    private fun client(context: Context): IWXAPI? {
        val appId = BuildConfig.WECHAT_APP_ID
        if (appId.isBlank()) return null
        api?.let { return it }
        return runCatching {
            WXAPIFactory.createWXAPI(context.applicationContext, appId, true).also {
                it.registerApp(appId)
                api = it
            }
        }.getOrNull()
    }
}
