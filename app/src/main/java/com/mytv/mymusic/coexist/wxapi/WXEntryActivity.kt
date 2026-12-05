package com.mytv.mymusic.coexist.wxapi

import com.mytv.mymusic.data.share.WeChatEntryActivity

/**
 * 共存包的包名是 com.mytv.mymusic.coexist，微信会按它查找回调组件。
 * 普通包不会启动这个类；两个 Activity 都在清单里声明，互不影响。
 */
class WXEntryActivity : WeChatEntryActivity()
