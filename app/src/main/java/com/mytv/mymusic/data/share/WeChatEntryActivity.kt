package com.mytv.mymusic.data.share

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.tencent.mm.opensdk.modelbase.BaseReq
import com.tencent.mm.opensdk.modelbase.BaseResp
import com.tencent.mm.opensdk.openapi.IWXAPIEventHandler

/**
 * 微信分享回调的公共实现。
 *
 * 微信要求回调 Activity 的全限定名必须是 `<应用包名>.wxapi.WXEntryActivity`，
 * 所以每个 applicationId 都要有一个只负责继承本类的子类（见 main 与 coexist 两个包）。
 * 分享完成后微信会拉起它，这里把结果交回 SDK 并立刻关闭，不显示任何界面。
 */
open class WeChatEntryActivity : Activity(), IWXAPIEventHandler {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
        finish()
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        WeChatShareSender.handleIntent(this, intent, this)
    }

    // 分享结果由微信界面自己展示成功/失败提示，第三方应用不需要再弹一次
    override fun onReq(req: BaseReq) = Unit

    override fun onResp(resp: BaseResp) = Unit
}
