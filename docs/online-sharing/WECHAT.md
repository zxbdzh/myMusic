# 分享到微信（网页卡片）

日期：2026-12-05
状态：客户端已实现，待配置微信开放平台 AppID 后真机验证。

## 效果

分享页的「微信」按钮把当前歌曲的网页链接作为一张卡片发到微信聊天：

- 卡片上显示「歌名 - 歌手」、描述「歌手 · 来自 myMusic」和封面缩略图；
- 点开卡片打开的就是链接对应的网页，不是图片；
- 链接按分享页的「卡片二维码」目标选择：选「在线听歌链接」时必须链接已就绪且验活，
  选「原歌曲链接」时用原曲链接，都没有可用地址就提示，不会发一个空卡片。

## 实现

用微信 OpenSDK 6.8.40 的 `WXWebpageObject`：

| 位置 | 作用 |
| --- | --- |
| `data/share/WeChatShare.kt` | 纯逻辑：标题/描述按 UTF-8 字节截断、链接校验、缩略图裁方并压到 32KB |
| `data/share/WeChatShareSender.kt` | 注册 OpenSDK、判断可用性、构造 `WXMediaMessage` + `SendMessageToWX.Req` |
| `data/share/WeChatEntryActivity.kt` | 回调公共实现；子类见 `wxapi/WXEntryActivity.kt` |
| `ui/player/share/ShareLyricsScreen.kt` | 分享页入口与结果提示 |

微信要求回调 Activity 必须是 `<应用包名>.wxapi.WXEntryActivity`，所以普通包和共存包各有一个空壳类：

- `com.mytv.mymusic.wxapi.WXEntryActivity`
- `com.mytv.mymusic.coexist.wxapi.WXEntryActivity`

两个都在 `AndroidManifest.xml` 里注册为 `exported=true`；没有用到的那个不会被拉起。

## 必须配置

微信开放平台按「Android 包名 + 应用签名」绑定 AppID，客户端不能运行时切换，也不能拿一个 AppID 同时覆盖两个包：

1. 在微信开放平台创建移动应用，填写包名与签名（签名用打包 keystore 的 MD5，去掉冒号并转小写）。
2. 普通包：构建时设置环境变量 `WECHAT_APP_ID=wx...`。
3. 共存包（`com.mytv.mymusic.coexist`）：单独登记一个移动应用，构建时设置
   `WECHAT_APP_ID_COEXIST=wx...`；未设置时共存包的微信入口不会出现。
4. CI：在仓库 Secrets 里配置同名变量；`.github/workflows/build.yml` 会把它们传给 Gradle。

没有配置 AppID 或设备没装微信时，分享页不显示微信按钮——这是有意的降级，避免给用户一个点了才知道不可用的入口。

## 已知边界

- 只分享到微信会话，没有做朋友圈（`WXSceneTimeline`）。
- 没有实现 OpenSDK 分享签名。开放平台默认不校验；如果以后在「管理中心 › 应用详情 › API 安全功能」开启了
  分享签名，需要由服务端用私钥签名后再下发 `msgSignature` / `thumbDataHash`，私钥不能进客户端。
- 卡片标题、描述、缩略图由客户端随请求提供，不依赖落地页的 `og:` 标签。缩略图优先用歌曲封面
  （中心裁方后压到 32KB 内）；没有封面时画应用图标。
- 微信版本过低、链接不是 http/https、链接带账号信息或是本机回环地址时，都会给出明确提示，不会发送失败卡片。
- 电视端不显示微信入口。

## 验证

1. 设置 `WECHAT_APP_ID`（和/或 `WECHAT_APP_ID_COEXIST`）后构建安装。
2. 打开任意歌曲的歌词分享页，点顶栏或操作条里的「微信」。
3. 微信应打开聊天选择页；发送后卡片显示歌名、歌手、缩略图，点开进入对应网页。
4. 在开放平台检查应用签名是否与安装包一致；签名不一致时微信会收不到请求或回调失败。

## 验证记录（2026-12-05）

在没有微信、没有 AppID 的独立 headless 模拟器（AVD `mymusic-accept-20261128`，端口 5630，与其它任务实例分开）上实际走了一遍：

- `pm list packages` 里没有 `com.tencent.mm`，生成的 `BuildConfig.WECHAT_APP_ID` 为空字符串；
- 从播放页「更多 › 分享歌词」进入分享页，顶栏只有「复制文字 / 保存图片 / 分享」，**没有微信入口**；
- 「保存图片」提示「已保存到相册 Pictures/myMusic」；
- 「分享」打开系统分享选择器（Sharing image），没有把内容发给任何联系人；
- 未安装微信，所以系统选择器里也没有微信目标，符合预期。

封面兜底和入口可见性另外由 `WeChatShareTest` 的 12 项单元测试覆盖（没有封面时生成应用图标缩略图、电视/缺 AppID/未装微信时隐藏入口）。

真实微信卡片和两类链接点击落地没有验证：本机没有 AppID，也没有在微信开放平台登记的测试签名。截图在 `F:/tmp/ego/shots/t119-*.png`。

