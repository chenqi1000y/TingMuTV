# Dot 开发与交付手册

[T15](https://github.com/chenqi1000y/TingMuTV/issues/15) 分三步：先完成代码与源码级测试，再构建离线测试 APK，最后做设备验收。**通过前一步不代表通过后一步。** 这份手册是操作和记录方法，不是构建报告或发布批准。

## 1. 源码先行

- 按[任务依赖](plan.md)逐项从主线基线开发，每项独立分支、单一用途提交、草稿 PR；关联 Issue，列文件范围、接口依赖和回滚方法。记录实际验证的完整提交号，避免把另一个版本的结果算到当前提交。
- 在 Dot 云端运行该任务适用的源码检查和离线测试，登记命令、工具版本、退出码、真实输出摘要。T04 的 Kotlin/JVM 状态测试不要求 Android 设备；pytest 检查的是源清单。具体命令见[该工程的构建说明](https://github.com/chenqi1000y/TingMuTV/blob/35417f84170f0034ef44fbd99912136c80b20a39/android/README.md)，换提交先核对配置。
- 能独立补齐的文件、测试、说明直接补，并记录「原缺项 → 修改文件/提交 → 实际验证 → 剩余限制」。缺 SDK 不停止不依赖它的代码工作；缺官方授权信号和真机证据不能用模拟结果代替。不得为省事使用本机、付费服务或未获授权的 SDK。

## 2. 代码完成后：构建与验证测试包

从已记录且工作树干净的候选提交构建，不要求 PR 已合并。T04 是无联网能力的 debug 演示，包名 `tv.tingmu.offlinedemo`，不含正式扫码或观看。以下命令适用于上述 T04 工程；先确认 JDK 17、Gradle 8.9、已获许可的 Android SDK 平台 35、Build Tools 34.0.0 以及官方命令行工具可用。命令不可用则记录失败环节，不把旧文件或局部编译结果当作新 APK。

在包含 `android/` 的候选提交根目录运行，确保 `apksigner`、`apkanalyzer` 位于 PATH：

```sh
set -eu
git rev-parse HEAD
test -z "$(git status --porcelain)"
cd android
gradle :app:testDebugUnitTest :app:assembleDebug
apk=app/build/outputs/apk/debug/app-debug.apk
test -s "$apk"
sha256sum "$apk"
wc -c < "$apk"
apksigner verify --verbose --print-certs "$apk"
apkanalyzer apk summary "$apk"
apkanalyzer manifest permissions "$apk"
```

将包名、versionCode、versionName 与候选源码对照，核实最终权限表没有 `android.permission.INTERNET`（仅限离线演示），不一致则停止交付。APK 文件的 SHA-256 标识该文件；签名证书的 SHA-256 指纹标识签名者，二者分别记录。只在获授权的测试交付位置提供实际 APK，仓库不存 APK、密钥库、口令或正式签名材料。保留文件字节数、摘要及验签结果，方便接收方对同一个文件复查。参见 Android 官方 [apksigner](https://developer.android.com/tools/apksigner) 和 [apkanalyzer](https://developer.android.com/tools/apkanalyzer)。

## 3. 真机安装与回归

- 只在获授权的测试设备上安装。首次安装与覆盖安装分开记录。覆盖测试要求同包名、同一测试证书，升级用更高 versionCode。从新的云端目录打出的默认 debug 包可能换了证书；不要卸载旧包来伪装升级成功，也不要拿正式密钥替代。不同证书或缺少第二版时，覆盖安装写「未验证」。远程更新还须按[更新契约](update.md)走系统安装确认。
- 在系统 TV 启动器打开应用。离线包应双站锁定；用遥控器左右切站，在等待中按返回、切后台再恢复，核对焦点、锁定状态和声音。直接启动 Activity 的仪器测试不能替代系统启动器和遥控器实测。
- 红果与抖音分别按[真机验收 A01–A14](qa.md)记录设备、系统/WebView、分辨率、按键、预期与实际；低内存盒子和电视分别留证。离线包不能证明扫码或播放通过。报告只含脱敏证据，不留真实登录码、账号、会话、完整设备序列号或私人链接。
- T13 后才复核正式发行。没有双站真机证据、正式签名或维护者批准，继续标为测试包，T15 保持开放。失败的候选停止分发；源码回滚用可审查的独立回退提交，不改写历史。

## 单次交付记录

| 项目 | 要填的证据 |
|---|---|
| 源码 | Issue、分支、PR、完整提交 SHA、修改范围与回滚方式 |
| 测试 | 环境及工具版本、命令、退出码、通过/失败/未测及原因 |
| 安装包 | 测试或正式、实际文件位置、字节数、文件 SHA-256、包名及版本 |
| 验签与权限 | apksigner 结果、证书 SHA-256、APK 内实际权限与预期的对照 |
| 设备 | 型号/系统、首次或覆盖安装、启动器和遥控器步骤、预期/实际、脱敏证据 |
| 未解事项 | 缺什么、影响哪些能力、已尝试的办法、恢复条件 |

没有产物就写「未生成 APK」；没有设备就写「未安装、未做真机验收」。不留空，也不填示例值冒充结果。
