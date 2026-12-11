# CLAUDE.md

## 提交规范

- 直接提交到 `main`，不要新建分支。
- 改动完成后自动 commit，用简洁的中文提交信息。
- 只提交本次任务相关的文件；工作区里其他未提交改动不要顺手带入。

## 安装包命名

- APK 输出命名为 `myMusic-<versionName>.apk`（如 `myMusic-1.0.apk`），格式与 myDV
  （`myDV-$appVersionName.apk`）一致，在 `app/build.gradle.kts` 的
  `androidComponents.onVariants` 里统一设置。
- 版本号策略：fork 用自己的 `versionName`（如 `1.1.1`，每次发版手动递增最后一位），
  `versionCode` 取 `VERSION_CODE` 环境变量；CI 用 `coexist-v<versionName>.<versionCode>`
  标签区分每次发布。Android 只按 `versionCode` 判断能否升级，`versionName` 仅用于展示和文件名，
  不跟官方 `1.1` 保持一致、也不影响包名和签名。
- `.github/workflows/build.yml` 以通配取 APK、下载 URL 由实际文件名推导，
  改名不影响发布流程。
- 应用内更新的下载落地文件名为 `myMusic-<versionName>.apk`
  （见 `data/update/UpdateRepository.kt`），与发布资产名保持一致。

## 构建

- 本机有 `local.properties`（被 `.gitignore` 忽略、未入库），`sdk.dir` 指向 `C:\Users\1\AppData\Local\Android\Sdk`，不用再设 `ANDROID_HOME`。
- Gradle 用 JDK 21：`JAVA_HOME=D:\env\.jdks\jdk-21.0.13.1+2`。Android Studio 自带的 `jbr`
  在这台机器上不存在，别照旧文档抄那个路径；没有 `JAVA_HOME` 时 gradlew 会直接报 invalid directory。
- 常用命令：`./gradlew :app:assembleDebug`、`./gradlew test`。
- 只验证编译改动用 `./gradlew :app:compileFullDebugKotlin`（变体是 `fullDebug` / `splitDebug`；共存包要设 `APP_ID_SUFFIX` 才有），比整包构建快得多。

## 共存包

- 共存包固定输出到 `app/build/outputs/release/`，文件名 `myMusic-<versionName>-coexist.apk`。
- **打包用 `pwsh -File scripts/coexist.ps1`**：自动取下一个 `versionCode` 并调用
  `assembleCoexistRelease`。包名固定 `com.mytv.mymusic.coexist`，可与官方包共存。
- 自动取号规则：`max(设备已装 coexist 版本, 本地记录 .coexist-version) + 1`，
  所以不用再手填。要看会取哪个号用 `-DryRun`，要指定号码用 `-VersionCode 200`。
  同包名安装低于已装版本会报「无法降级安装」，这条规则就是为了避开它。
- 手动跑 Gradle 时仍需 `$env:APP_ID_SUFFIX=".coexist"` + `$env:VERSION_CODE=<递增号>`；
  未设 `APP_ID_SUFFIX` 时任务会直接失败。
- 仓库没有 release keystore 时使用 debug 签名；任务会校验 `APP_ID_SUFFIX`，未设置直接失败。
- 不要把 `app/build/outputs/apk/release/` 里的普通包改名当作共存包发出去。

## 更新源

- 更新清单与下载页的仓库由构建期 `BuildConfig.UPDATE_REPOSITORY` 决定，见
  `app/build.gradle.kts`：官方包是 `mytv-android/myMusic`，共存包（`APP_ID_SUFFIX=.coexist`）
  是 `zxbdzh/myMusic`。两边签名不同，共存包去官方 Releases 只会装不上。
- 改仓库名只改 `app/build.gradle.kts` 的 `UPSTREAM_REPOSITORY` / `FORK_REPOSITORY`，
  `UpdateRepository` 里的两个 URL 由它推导，不要各自写死。
- 检查更新时以同仓库 GitHub 直连的清单为准：直连失败或超时才并发回退镜像，镜像按最高构建号
  裁决；只有镜像旧清单时提示「暂时无法确认」，不能报「已是最新版本」。测速顺序只用于下载选线，
  不要拿快慢决定清单权威性。实现见 `data/update/UpdateManifestChecker.kt`，
  回归见 `UpdateManifestCheckTest.kt`。

## 同步官方

- 判断有没有官方更新只看提交，不看 Releases 页面：`git fetch origin main --tags`，
  用 `git ls-remote --tags origin 'v*'` 按版本号取最高的正式发行标签，记下它指向的提交；
  不要用 `gh release list` 或 Release 页面当依据。
- 只同步到该正式发行标签的提交，不把尚未发版的 `origin/main` 新提交一起并进来。
  合并前用 `git log --oneline <官方提交> ^fork/main` 确认待同步范围，用
  `git merge-base --is-ancestor <官方提交> fork/main` 判断是否已同步。
- 发版前确认 `.github/workflows/build.yml` 的共存 job 仍生成
  `packages["com.mytv.mymusic.coexist"]` 并在发布前用 jq 校验；清单缺这一项时旧版收不到更新。

## 发版（GitHub Actions）

- 官方包只在 `mytv-android/myMusic` 发布；fork 上的 `coexist-release` job 发共存包，
  标签前缀 `coexist-v<versionName>.<versionCode>`，不复用官方 `v` 标签。
- 共存包 versionCode 以本机已有的 107 为基线，取 `max(107, fork 已发布最高 coexist-v* 序号) + 1`；
  远端还没有标签时第一次固定是 108。发布前会和已有 `coexist-v*` 标签比一次，号不更大直接失败。
- `workflow_dispatch` 仍可用 `version_code` 指定，但必须高于基线和已发布最高值。
- `coexist-release` 带串行 `concurrency`：连续 push 排队执行，后一次等前一次打完标签再取号，
  避免重复发包或撞号；官方 `release` 仍只在 `mytv-android/myMusic` 上跑。
- fork 需要配置 `SIGNING_PROPERTIES`、`SIGN_KEY` 两个 secret。当前 fork 使用与本机
  107 共存包一致的 debug.keystore 签名，保证能覆盖安装；缺任一项会直接失败。
- 发布说明固定写在 `docs/release/coexist-v<versionName>.md`：正文进 GitHub Release，
  末尾 `## 应用内更新 notes` 下的 JSON 数组进 `update.json` 的 `notes`。缺文件或数组不合法时
  CI 直接失败，不再拿提交标题当更新说明。发版前先补这个文件，只写用户可感知的变化和必要操作。
