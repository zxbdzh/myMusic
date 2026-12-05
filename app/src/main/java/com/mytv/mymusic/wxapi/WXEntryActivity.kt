package com.mytv.mymusic.wxapi

import com.mytv.mymusic.data.share.WeChatEntryActivity

/**
 * 微信按「应用包名 + .wxapi.WXEntryActivity」固定查找回调组件。
 * 逻辑在 [WeChatEntryActivity]；这个空壳只是为了提供官方要求的类名。
 */
class WXEntryActivity : WeChatEntryActivity()
