# 厅幕 TV ｜ DOT 全流程开发与 APK 交付手册

受托执行者从 [启动提示词](DOT-PROMPT.md) 开始。目标是在 Android TV 上用普通遥控器登录、找剧、连续看剧，最后交付能安装的 APK 和可复现源码。范围包括 T01–T15。仓库起点为设计资料，先检查最新分支，已有实现能复用就接着做。

## 1. 确认输入

|资料|用途|
|---|---|
|[AGENTS.md](../AGENTS.md) 与 [计划](plan.md)|连续开发模式、任务依赖、验收责任|
|[index.html](../index.html) 与 [预览图](../design/preview/)|克隆后在浏览器打开，逐屏操作，记录焦点与返回行为|
|[首页规格](../design/spec.md)、[剧库规格](../design/library.md)、[产品流程](product.md)|布局、遥控器操作、异常处理|
|[架构](architecture.md)、[广告规则](ads.md)、[更新接口](update.md)|原生层、平台能力、后台边界|
|[验收](qa.md) 与 [Issues](https://github.com/chenqi1000y/TingMuTV/issues)|A01–A14 和每项交付物|

视觉冲突以最新 index.html 和 design/preview 为准。登录、内容来源、广告、升级与验收以功能文档和真实设备证据为准。HTML 内的随机二维码、模拟确认、虚构片库、静态剧照计时器、外开对照按钮和模拟升级只供评审，不随正式 APK 发布。禁止把整个 HTML 放进 WebView 交差。

## 2. 连续执行

1. 克隆 https://github.com/chenqi1000y/TingMuTV 或复用已有工作区。确认远端、分支、未提交变更。首次从 PR #26 最新 head 建 codex/dot-android-tv，核对 main 的设计增量，续跑用已有分支与提交。保留他人改动。无法写远端时本地继续并交付补丁。
2. 建立 docs/progress.md，逐行记录任务号、状态、变更文件、验证命令与结果、证据路径、未决条件、下一个动作。每完成一段更新并提交。断点恢复先核对实际文件、Git 日志及构建结果，不能只信上次总结。
3. 一次执行覆盖全计划，允许一个集成分支、分阶段提交和一个草稿 PR。无需每项询问、逐个等待合并或停在脚手架。无 GitHub 写权限时用本地记录。不要擅自公开发布 APK、合并主分支或更改账号权限。
4. 安装和配置项目所需的受信任工具，记录 JDK、SDK、Build Tools、Gradle、AGP、Kotlin、Compose 版本。选择兼容的稳定组合，提交 Wrapper、校验值和固定版本依赖。先运行最小构建，再继续叠加功能。没有本地 SDK 时可用具备 Android SDK 的 CI 构建并取回产物，检查任务日志及实际下载文件。
5. 每次失败都读日志、定位、修改、复测。单项受阻时记录证据并继续独立项。需要用户扫码时只要求用户在官方页面亲自确认。设备、正式签名或后台缺失时先完成可做的开发、自动测试和测试包。只在所有独立工作完成后集中列出仍需外部条件的项。

## 3. 工程基线

- Kotlin、Compose for TV、单 Activity、AndroidX WebKit。现有离线包名 tv.tingmu.offlinedemo，minSdk 23。保留这一变体，另建真实联网变体并区分测试与正式包名。若仓库已确定其他包名或签名，以已有发布身份为准。正式签名之前在交付报告列明包名、minSdk、targetSdk、versionCode、versionName，后续升级保持包名和签名连续、版本码递增。
- Android TV 横屏，配置电视启动入口、图标、横幅和无需触屏的特性声明。所有关键流程用方向键、确认和返回可达。禁用依赖鼠标悬停、触屏或手机投屏的关键操作。参考 [Android TV 官方指南](https://developer.android.com/training/tv/get-started/create)。
- 建议一个 app 模块起步，按 ui、domain、platform/hongguo、platform/douyin、viewer、storage、ads、update 分包。平台隔离、登录状态、播放控制与 UI 分开测试。只保留一个前台播放器。测试替身只进 test、androidTest 或独立演示构建。联网 debug 默认接真实平台并保持扫码限制，已有离线 debug 继续保持断网。
- 将平台能力建模为可验证、不可用或待测，覆盖二维码、确认、退出、目录、搜索、选集、进度与播放控制。正式构建不得用假成功、预置账号、样例数据填补缺失能力。遇到官方页面无法提供的能力，记录受影响的用户路径，保持相应任务开放。

## 4. 执行顺序

|阶段|任务与操作|完成证据|
|---|---|---|
|工程与验证|T04 起最小工程，同时启动 T01、T02。先用受控测试页测状态机，再在目标 WebView 验证官方页面。T03 汇总可行性|能启动的 debug APK、版本矩阵、两站报告和登录报告|
|原生体验|T05、T06、T07、T08。开机双卡、焦点、扫码守卫、退出、设置及状态隔离|设备截图、按键走查、取消后迟到确认等测试|
|网页与剧库|T09 完成网页承载、生命周期和遥控器。T10、T11 逐平台接入推荐、找剧、榜单、详情、分组选集、记录、收藏及播放|两平台分别通过扫码、选剧、两部各两集、退出与重进测试|
|广告与升级|T12 与网页联调，T14 在 T08 后独立进行，不等自建后台上线|广告开关对照、模拟服务测试、真实升级状态|
|交付|T13 执行 A01–A14，T15 从 T04 开始反复打包，最后用干净工作区复建并验证实际交付文件|测试报告、APK、摘要、签名验证及安装结果|

T03 可先记录单站结果，另一站待验证不能导致已具备条件的平台停工。依赖未满足时可以开发模块和测试，不能提前把对应联调标为通过。

## 5. 用户实际走的路径

- 首页按 [双卡](../design/preview/home.png) 只展示红果、抖音及设置。官方入口分别为 [红果短剧](https://hongguoduanju.com/) 和 [抖音短剧专栏](https://www.douyin.com/series)。抖音要验证登录后仍回短剧专栏。桌面入口已见扫码选项，电视 WebView 支持情况仍需实测。
- [扫码页](../design/preview/qr.png) 只承载对应站点官方扫码流程。扫码、手机确认、官方确认生效分开处理。不能确认时保持锁定。切站、过期、取消使旧结果失效。锁定时所有入口包括历史、深链、媒体键、进程恢复均不得出现正片或声音。官方登录数据留在平台受控环境内，不导出凭据。
- [红果](../design/preview/lib.png) 与 [抖音](../design/preview/dy.png) 复用布局和按键，分别用暖红与青蓝强调。左栏、横幅、七列海报、分类与续播。每个平台用独立稳定作品 ID 保存历史、收藏、点赞、追更。只有本地标记时说明本地保存，不冒充平台同步。
- [详情](../design/preview/info.png) 每 30 集分组，跨组边界、目录缺页、取消与返回保留焦点。[播放](../design/preview/play.png) 保持竖屏比例，[侧栏](../design/preview/drawer.png) 可切集。确认暂停，左右跳 10 秒，上选集，下控制栏。倍速与连播按可用能力交付。无真实进度反馈时只显示最近打开的集。退后台、切站、失效时停止播放。
- 广告过滤按平台独立，登录、授权、字幕、播放与权益提示优先保护。未观察到广告记未验证。更新采用自建后台契约，用户稍后提供服务。后台未配置仍可启动和观看，设置明确显示待配置，不自动连虚构域名。先用本地测试服务覆盖无新版、错误包、取消和成功升级，再验证真实后台。

## 6. 构建和安装

以下为目标工程创建后的命令，模块固定为 app，PR #26 还没有 Wrapper，先用可用 Gradle 生成；原分支禁用 release，后续仅为真实变体开放。Windows 在仓库的 android/ 目录执行，其他系统改用 ./gradlew。实际路径有变化须同步更新构建说明与 CI。

```powershell
.\gradlew.bat --version
.\gradlew.bat clean :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
adb devices -l
```

检查每条命令退出码。选择指定测试设备，避免误装到其他设备。使用可用 SDK 的 platform-tools 和 build-tools。以下命令中的设备序列号由执行者根据实际测试设备设置。

```powershell
$apk = (Resolve-Path 'app/build/outputs/apk/debug/app-debug.apk').Path
apksigner verify --verbose --print-certs $apk
Get-FileHash -Algorithm SHA256 -LiteralPath $apk
adb -s $env:ANDROID_SERIAL install -r $apk
.\gradlew.bat :app:connectedDebugAndroidTest
```

从电视桌面实际启动，检查方向键、首次锁定和退出。测试覆盖 720p、1080p、4K，报告区分模拟器和实体电视。签名不匹配时不得直接卸载用户已有应用，换用隔离测试设备或独立测试包名。参考 [命令行构建](https://developer.android.com/build/building-cmdline)。

正式版只使用项目方授权的发布签名。通过受保护的本地配置或 CI 密钥注入，不提交 keystore、口令、local.properties、账号数据或真实登录码。不得临时生成另一个发布身份替换已有签名。签名条件齐全时运行以下任务。

```powershell
.\gradlew.bat :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease
Get-ChildItem -Path app/build/outputs/apk/release -Filter *.apk -Recurse
```

定位实际已签名通用 APK，替换上文 $apk 并重复签名验证、摘要、安装和启动。校验签名证书指纹符合项目方记录，检查包名、版本、非调试标志，验证旧版到新版覆盖安装。不可将未签名包、debug 签名包或 AAB 改名为正式 APK。参考 [应用签名](https://developer.android.com/studio/publish/app-signing) 和 [apksigner](https://developer.android.com/tools/apksigner)。

## 7. 交付判定

在本地 dist/ 或受控 CI 产物区交付，避免将二进制和私密日志提交公共仓库。创建下列文件并逐个确认存在、非空、可取回。交付后重新计算摘要，确保与测试的 APK 一致。

|交付物|要求|
|---|---|
|TingMuTV-版本-debug.apk|尽早生成可安装的测试包，清楚标出哪些真实能力已通过|
|TingMuTV-版本-release.apk|仅在项目方签名可用、构建与验证通过时提供。未完成真机验收只能标候选包|
|SHA256SUMS.txt、BUILD.md|每个 APK 的 SHA-256、源码提交、工具链、构建命令、证书公开指纹、安装与回退说明|
|QA.md、CHANGELOG.md、screenshots/|A01–A14 逐项结果与设备、两平台差异、广告覆盖、更新联调、已知限制及脱敏截图|

**可发布成品**要求签名、实际安装、双站扫码和真实连续播放通过，A01–A14 均有证据，无未解决的发布阻断。后台尚未提供时 A13 标待联调，照常交付测试包或候选包。缺真机、扫码或发布密钥时交付可用的最高等级，明确标记待验收。未生成 APK 时只能报告构建受阻，附最后失败命令及日志摘要。

最终回复第一行给 APK 可点击路径或可下载产物链接及等级。随后给出版本、SHA-256、源码分支与提交、测试报告、真实通过与待验证清单。若需用户操作，只列当前仍不可替代的具体步骤和恢复执行方式。
