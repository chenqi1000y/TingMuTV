# 联网 Debug APK：构建、取回及核验

该流程使用公共仓库的 GitHub 托管标准 Ubuntu 24.04 runner。只读检出触发运行的完整提交，使用预装 JDK 17、Android API 35、Build Tools 34.0.0 和项目的 Gradle 8.9 Wrapper。不运行 sdkmanager、不接受新许可、不要求发布密钥、不上传私钥。公开仓库上此标准 runner 可用；没有改用自托管或付费 runner 的后备逻辑。

1. 向 `feat/tingmu-network-integration` 推送源码后，在 **Actions → Build and verify Android TV online Debug APK** 找到相同提交。新 workflow 首次出现在任务分支即可由 push 触发；GitHub 的手动入口要求默认分支也有该 workflow。工作流可由仓库其他工作流直接调用。
2. 下载同一提交、同一次尝试的 **TingMuTV-online-debug-…** 和 **TingMuTV-build-evidence-…** 两份产物，保留 3 天，不创建 Release。解压，把 APK 和 `SHA256SUMS` 放在同一目录，在 Linux 用 `sha256sum -c SHA256SUMS` 核对实际字节；Windows PowerShell 可用 `(Get-FileHash .\TingMuTV-online-debug.apk -Algorithm SHA256).Hash` 比对。
3. `source.txt` 记录提交及运行链接；`signature.txt` 是 apksigner 对该 APK 的验签和证书指纹；`online-AndroidManifest.xml` 是从 APK 重新解码的清单。`build-checks.json` 来自合并的离线清单、解码的联网清单和实际 Gradle 单测报告，而非预设用例数。`source-tests.xml` 是隔离 Python 环境中 pytest 的实际回执。测试包 `tv.tingmu.app.debug` 和旧离线包 `tv.tingmu.offlinedemo` 可共存。CI 使用临时 Debug 调试证书；不同运行的指纹通常不同，不能当作正式签名或推断可覆盖升级。
4. **安装前先判断是否已有同包名版本。** 在未装过 `tv.tingmu.app.debug` 的授权测试电视或全新模拟器上，可运行 `adb install TingMuTV-online-debug.apk`，再从电视桌面打开厅幕。已有同包名时，先核对旧包和本次 APK 的 `apksigner verify --print-certs` 证书 SHA-256 指纹及版本；不能只比较 APK 文件摘要或版本名。证书不同或无法确认旧证书时，**保留原包和数据，不尝试覆盖，不为测试卸载**，改用干净的测试设备或模拟器。应用清单禁用备份，不应假定卸载后可恢复。真实设备的登录、连续选集、播放、遥控焦点和画面证据须另测。

   例如，[运行 50462805527](https://github.com/chenqi1000y/TingMuTV/actions/runs/50462805527) 和 [运行 50469484625](https://github.com/chenqi1000y/TingMuTV/actions/runs/50469484625) 的测试包都是 `tv.tingmu.app.debug`、`versionCode=1`，但证书不同，不能原位覆盖。Debug 包也不是正式 `tv.tingmu.app` 的升级包；正式升级须另用匹配的发布签名及更高的 `versionCode` 验证。

## 可复核来源

Gradle 8.9 binary ZIP 和 Wrapper JAR 的 SHA-256 来自 [Gradle 官方版本校验表](https://gradle.org/release-checksums/#gradle-8-9)。Wrapper 由校验通过的官方 Gradle 8.9 在独立空工程生成。Action 固定至 [actions/checkout 版本](https://github.com/actions/checkout/releases/tag/v7.0.1) 与 [actions/upload-artifact 版本](https://github.com/actions/upload-artifact/releases/tag/v7.0.2) 对应的完整提交。若 [runner 的预装软件](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2404-Readme.md) 不再包含所需 SDK，此流程会报错，不自动安装。

## 单独的 Android TV 模拟器验收

应用 APK 及其原验签证据先上传。随后同一个临时 runner 用同一 Debug 签名组装 instrumentation 测试 APK，核对其证书及目标 APK 未变。独立 TV job 从**同一次运行**按产物 ID 取回两份 APK，核对 SHA-256，再执行安装、冷启动和遥控器方向键测试；不会传递 keystore，也不假设不同 CI 运行的证书相同。

官方 [Android TV SDK 系统镜像目录](https://dl.google.com/android/repository/sys-img/android-tv/sys-img2-3.xml) 当前提供 Android TV API 36 x86_64。本项目 APK 支持该版本，不使用手机镜像替代。TV job 只在公共标准 Ubuntu x64 runner 上运行，依赖 KVM。如需获取官方 Emulator/TV 镜像，只允许 Android SDK Manager 使用 runner 已有许可；不调用许可接受命令，遇到新条款即跳过。没有 KVM、无法使用官方 TV 工具/镜像时，`TingMuTV-tv-smoke-…` 回执写明跳过原因；本地或 CI 组装测试 APK 不能代替执行证据。

回执只记录提交、APK 摘要、模拟器镜像/版本和安装、启动、选控测试的结果；不保存账号、网页日志、凭据或任何授权画面。此验收不代表真实电视/盒子上的联网、扫码、视频播放或连续选集通过。

TV 模拟器测试前必须验证飞行模式已开启且系统没有活动默认网络；没有电话服务的电视不操作蜂窝数据。三组仪器用例分别报告，支持独立 WebView 配置时报告真实绑定验证；不支持时真实绑定项回执为 SKIP，独立的两站锁定用例仍须通过。仅当冷启动后的前台及可访问性树都确认是本应用的 HOME，且截图是 1920×1080 时，才在同一 TV 回执产物中附上 `home-1080p.png`；没有授权页、二维码、播放页或截图设计验收。

模拟器启动先开 adb，再等待官方 TV AVD 同时出现指定串号并完成开机。原因不明的启动失败最多重试一次，仍用清空数据的同一官方镜像；可识别的端口、KVM、资源或镜像配置故障不会重试。未完成开机不安装任何 APK。回执只给出标准化诊断、等待时间及 adb 连接状态；不上传模拟器原始日志。

TV job 使用官方 Emulator 的 [`-no-ethernet` 源码选项](https://android.googlesource.com/platform/external/qemu/+/d446eb2c8d5205870c10c12190b938bff4a16820^1..d446eb2c8d5205870c10c12190b938bff4a16820/)。下载 SDK 与 APK 后，模拟器和独立 adb 服务在 [Linux 网络命名空间](https://github.com/iproute2/iproute2/blob/main/man/man8/ip-netns.8.in) 中以原 runner 的非 root 身份运行。sudo 只创建一次性命名空间、开启其回环及最终清理；不改主机防火墙或路由，也不向测试进程传凭据、代理配置或已有 ADB 会话。

安装前、截图前后及每组测试前分别验证：该进程和模拟器确在同一个独立命名空间，只有回环接口和本地路由；Android 飞行模式开启且 ConnectivityService 没有默认或已注册网络。模拟器内核仍可能有虚拟默认路由，回执如实标注是否存在；不能把它混同为可用的宿主外联。任一证据不可验证则不继续，不收集或上传原始网络诊断、地址、命名空间路径或流量。

TV smoke 固定保留 SwiftShader 的 OpenGL ES 软件渲染，并用 [Android Emulator 官方参数](https://developer.android.com/studio/run/emulator-troubleshooting) 在该次验证中请求关闭 Vulkan。模拟器 37.3.10 的 CI 曾在安装及冷启动通过后、首个仪器用例尚未结束时中断；模拟器退出状态 139 与 SIGSEGV 一致，但没有证据能定位到 Vulkan 或具体调用。此项是单变量验证，不改变 APK、TV 镜像、KVM、网络隔离或截图的安全条件，也不代表真实设备图形或播放验收。
