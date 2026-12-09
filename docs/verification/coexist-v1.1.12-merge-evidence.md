# 共存包 1.1.12 合入证据（task/170）

## 1. 比较基线

- 实际发布基线：`fork/main` = `44675170`（远端 `refs/heads/main` 与本地一致）。
- 已发布最高版本：`coexist-v1.1.11.129`，标签同样指向 `44675170`。
- 候选：本分支 `task/170`，源码提交 `f852e201`（后续只追加本文档，不改 `app/` 与 `.github/`）。
- `git merge-base --is-ancestor fork/main HEAD` → 真，候选已包含发布基线全部内容。

## 2. 候选完整提交（fork/main..HEAD）

```
f852e201 chore(发版): 准备共存包 1.1.12 发布
24d06a8b feat(歌词): 播放页可按歌曲调整歌词延迟
bc3adabb docs(音频输出): 说明直通只对 HDMI/光纤有效…
8592a0c3 feat(音频输出): 杜比/DTS 压缩音轨可直通给音响…
0559528b fix(打开方式): 歌单/脚本过滤器不再声明 */*…
a7e880be feat(频谱): 改为底部全宽舞台并支持三种样式
fd0ac66a ui(播放页): 底部工具栏去掉重复的更多菜单…
db0e7988 fix(桌面歌词): 命令锁提前声明，修复启动构造期空指针
4c330e40 fix(墙): 队列铺完即止，不再循环铺同一批封面
75db35e7 feat(墙): 移植占位场补歌、队列移出与重复录音去重
17a65723 fix(更新): 修复共存包自动更新并同步 1.1.10 基线
```

其中 `24d06a8b`…`db0e7988` 共 7 个是官方正式提交；`17a65723`、`75db35e7`、`4c330e40` 是本分支提交；`f852e201` 是发版准备。

## 3. 净差异来源审计（fork/main..HEAD，47 个文件）

| 来源 | 文件 | 依据 |
| --- | --- | --- |
| 官方正式提交（7 个，到 v1.1.155） | `README.md`、`AndroidManifest.xml`、`AppStore.kt`、`PlaybackService.kt`、`RhythmAudioSink.kt`、`AppUi.kt`、`LyricsParser.kt`、`MusicViewModel.kt`、`PlayerScreen.kt`、`PhonePlayer.kt`、`TabletopPlayer.kt`、`TvPlayer.kt`、`WidePlayer.kt`、`stage/*`、`LyricsSettingsScreen.kt`、`SettingsSubScreens.kt` 及对应测试 | `24d06a8b` 等 7 个官方提交；逐文件 `git log fork/main..HEAD -- <file>` 可追溯 |
| 共存清单/签名预检修复 | `.github/workflows/build.yml`、`UpdateInstallPolicy.kt`、`UpdateRepository.kt`、`AboutScreen.kt`、`UpdateManifestTest.kt`、`UpdateInstallPolicyTest.kt` | `17a65723`，提交信息与 `packages`/jq 校验一致 |
| 自用封面墙（铺完即止） | `ui/poster/*`、`wall` 相关测试 | `75db35e7` 与 fork/main 的 `3f1654c2` 内容一致（差异仅更新修复文件）；净差异来自 `4c330e40` |
| 发版 | `app/build.gradle.kts`（1.1.12）、`docs/release/coexist-v1.1.12.md`、`CLAUDE.md`（同步规则） | `f852e201` |

结论：净差异中未发现投稿分支带入的无关改动。

复核命令：

- `git diff --name-only fork/main..HEAD` → 47 个文件，全部可归入上表。
- `git diff --stat 75db35e7 3f1654c2` → 仅 `build.yml` 与更新相关文件不同（`75db35e7` 带有 `17a65723` 的清单修复），封面墙代码本身一致。

## 4. 最终 versionCode

CI 的真实规则（`.github/workflows/build.yml` 的 `Resolve version code`）：

```
base=107
for t in $(git tag --list 'coexist-v*'); do
  n="${t##*coexist-v}"; n="${n##*.}"
  [ "$n" -gt "$published" ] && published="$n"
done
floor=max(published, base); code=floor+1
```

用远端权威标签模拟同一段逻辑：

```
$ git ls-remote --tags fork | sed 's#.*refs/tags/##' | grep -v '\^{}' | grep '^coexist-v'
...
published=129 floor=129 code=130
```

`assembleCoexistRelease` 通过 `VERSION_CODE=130` 写入 `defaultConfig.versionCode`，所以 APK 的最终 versionCode 是 **130**。

## 5. 包名

- `app/build.gradle.kts`：`defaultConfig.applicationId = "com.mytv.mymusic"`；release 构建在设置 `APP_ID_SUFFIX` 时执行 `applicationIdSuffix = ".coexist"`。
- CI 的共存任务固定 `APP_ID_SUFFIX: .coexist`，并在构建后校验生成的 `BuildConfig.APPLICATION_ID = "com.mytv.mymusic.coexist"`，再用 `aapt2 dump packagename` 校验 APK，包名不符直接失败。

本地按同一规则构建并回读 APK：

本地按同一规则构建并回读 APK（源码提交 `f852e201`，构建时工作树只多出未跟踪的本文档）：

```
APP_ID_SUFFIX=.coexist VERSION_CODE=130 ./gradlew :app:assembleCoexistRelease
```

结果：`BUILD SUCCESSFUL in 7m 50s`，产物 `app/build/outputs/release/myMusic-1.1.12-coexist.apk`（29,539,611 字节）。

- `output-metadata.json`：`applicationId = com.mytv.mymusic.coexist`、`versionCode = 130`、`versionName = 1.1.12`。
- `aapt2 dump packagename` → `com.mytv.mymusic.coexist`。
- `aapt2 dump badging` → `package: name='com.mytv.mymusic.coexist' versionCode='130' versionName='1.1.12'`。
- 生成的 `BuildConfig.java`：`APPLICATION_ID = "com.mytv.mymusic.coexist"`、`UPDATE_REPOSITORY = "zxbdzh/myMusic"`。

## 6. 旧版能选中 universal

对照：已发布的 `coexist-v1.1.11.129` 线上清单只有顶层 `apk`，没有 `packages`，正是本次要修的漏发。

- 清单由 CI 生成 `packages:{($pkg):{universal:{url,size,sha256}}}`，`$pkg` 取实际 APK 包名（`com.mytv.mymusic.coexist`），发布前用 `jq` 断言 `packages["com.mytv.mymusic.coexist"].universal.sha256` 存在。
- 客户端选择逻辑 `UpdateManifest.selectApk`：先取 `packages[本机包名]`，再按设备 ABI 找键，找不到就用 `universal`，所以只带 `universal` 的共存清单能被旧版选中。
- 定向测试（`UpdateManifestTest`）：
  - `coexistManifestEntryIsSelectableByItsOwnPackage`：`packages["com.mytv.mymusic.coexist"]["universal"]` 能被本包名选中。
  - `coexistReleaseManifestKeepsPackageEntryForSelfUpdate`：工作流必须生成 `packages[本机包名]`。

## 7. 验证记录

| 验证 | 所用提交/树 | 命令 | 结果 |
| --- | --- | --- | --- |
| 编译 | `c18a8263` 的树（合并后、提交前） | `./gradlew :app:compileFullDebugKotlin` | 成功 |
| 定向单测 | `c18a8263` 的树 | `:app:testFullDebugUnitTest`（更新/封面墙/舞台/歌词共 21 类） | 296 用例，0 失败，0 错误 |
| 更新相关单测 | `f852e201` | `:app:testFullDebugUnitTest --tests "com.github.mytv.music.data.update.*" --tests "com.github.mytv.music.UpdatePromptTest"` | exit 0 |
| 共存 release 构建 | `f852e201` | `APP_ID_SUFFIX=.coexist VERSION_CODE=130 ./gradlew :app:assembleCoexistRelease` | BUILD SUCCESSFUL，7m 50s；包名/versionCode 回读见第 5 节 |

本文档提交只改文档，不改变上述源码验证对应的树。
