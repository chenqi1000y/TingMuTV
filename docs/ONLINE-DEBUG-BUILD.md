# 联网 Debug APK：构建、取回及核验

该流程使用公共仓库的 GitHub 托管标准 Ubuntu 24.04 runner。只读检出触发运行的完整提交，使用预装 JDK 17、Android API 35、Build Tools 34.0.0 和项目的 Gradle 8.9 Wrapper。不运行 sdkmanager、不接受新许可、不要求发布密钥、不上传私钥。公开仓库上此标准 runner 可用；没有改用自托管或付费 runner 的后备逻辑。

1. 向 `feat/tingmu-network-integration` 推送源码后，在 **Actions → Build and verify Android TV online Debug APK** 找到相同提交。新 workflow 首次出现在任务分支即可由 push 触发；GitHub 的手动入口要求默认分支也有该 workflow。工作流可由仓库其他工作流直接调用。
2. 下载同一提交、同一次尝试的 **TingMuTV-online-debug-…** 和 **TingMuTV-build-evidence-…** 两份产物，保留 3 天，不创建 Release。解压，把 APK 和 `SHA256SUMS` 放在同一目录，在 Linux 用 `sha256sum -c SHA256SUMS` 核对实际字节；Windows PowerShell 可用 `(Get-FileHash .\TingMuTV-online-debug.apk -Algorithm SHA256).Hash` 比对。
3. `source.txt` 记录提交及运行链接；`signature.txt` 是 apksigner 对该 APK 的验签和证书指纹；`online-AndroidManifest.xml` 是从 APK 重新解码的清单。`build-checks.json` 来自合并的离线清单、解码的联网清单和实际 Gradle 单测报告，而非预设用例数。`source-tests.xml` 是隔离 Python 环境中 pytest 的实际回执。测试包 `tv.tingmu.app.debug` 和旧离线包 `tv.tingmu.offlinedemo` 可共存。CI 使用临时 Debug 调试证书；不同运行的指纹通常不同，不能当作正式签名或推断可覆盖升级。
4. **安装前先判断是否已有同包名版本。** 在未装过 `tv.tingmu.app.debug` 的授权测试电视或盒子上，可运行 `adb install TingMuTV-online-debug.apk`，再从电视桌面打开厅幕。已有同包名时，先核对旧包和本次 APK 的 `apksigner verify --print-certs` 证书 SHA-256 指纹及版本；不能只比较 APK 文件摘要或版本名。证书不同或无法确认旧证书时，**保留原包和数据，不尝试覆盖，不为测试卸载**，改用干净的测试设备。应用清单禁用备份，不应假定卸载后可恢复。真实设备的登录、连续选集、播放、遥控焦点和画面证据须另测。

   例如，[运行 50462805527](https://github.com/chenqi1000y/TingMuTV/actions/runs/50462805527) 和 [运行 50469484625](https://github.com/chenqi1000y/TingMuTV/actions/runs/50469484625) 的测试包都是 `tv.tingmu.app.debug`、`versionCode=1`，但证书不同，不能原位覆盖。Debug 包也不是正式 `tv.tingmu.app` 的升级包；正式升级须另用匹配的发布签名及更高的 `versionCode` 验证。

## 可复核来源

Gradle 8.9 binary ZIP 和 Wrapper JAR 的 SHA-256 来自 [Gradle 官方版本校验表](https://gradle.org/release-checksums/#gradle-8-9)。Wrapper 由校验通过的官方 Gradle 8.9 在独立空工程生成。Action 固定至 [actions/checkout 版本](https://github.com/actions/checkout/releases/tag/v7.0.1) 与 [actions/upload-artifact 版本](https://github.com/actions/upload-artifact/releases/tag/v7.0.2) 对应的完整提交。若 [runner 的预装软件](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2404-Readme.md) 不再包含所需 SDK，此流程会报错，不自动安装。

## 真机验收

当前 CI 只编译和核验 APK，不启动模拟器、不安装测试包到设备，不代表任何设备功能通过。交付 APK 后由用户在授权的 Android TV 或盒子上测试。请分开记录安装和启动、遥控器与焦点、官方扫码登录、播放和连续切集；没有实际验证的项目保持未验收。

发现问题时，记录设备型号、Android 和 WebView 版本、分辨率、重现步骤、预期及实际结果。不要发送账号、二维码、Cookie、会话令牌或含这些信息的截图。
